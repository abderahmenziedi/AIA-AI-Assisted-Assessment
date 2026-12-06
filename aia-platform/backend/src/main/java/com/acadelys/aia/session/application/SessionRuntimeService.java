package com.acadelys.aia.session.application;

import com.acadelys.aia.candidate.application.InvitationTokens;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.candidate.domain.InvitationStatus;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.candidate.infrastructure.CandidateRepository;
import com.acadelys.aia.candidate.infrastructure.InvitationRepository;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.infrastructure.ratelimit.RateLimiterService;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.organization.domain.Organization;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.RuntimeState;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.SaveAnswerResponse;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.StepDetail;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.StepSummary;
import com.acadelys.aia.session.application.SessionContentAssembler.ResolvedQuestion;
import com.acadelys.aia.session.application.SessionJsonCodec.QuestionRefDoc;
import com.acadelys.aia.session.domain.Answer;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.domain.SessionStatus;
import com.acadelys.aia.session.domain.SessionStep;
import com.acadelys.aia.session.domain.SessionStepStatus;
import com.acadelys.aia.session.infrastructure.AnswerRepository;
import com.acadelys.aia.session.infrastructure.AssessmentSessionRepository;
import com.acadelys.aia.session.infrastructure.SessionStepRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Candidate assessment runtime (architecture doc §13). The consumed P6
 * invitation token is the only credential: every operation resolves
 * hash(token) → invitation → application → session, so ownership can
 * never be forged by ids — a candidate physically cannot name another
 * session.
 *
 * <p>Timer authority: the backend computes {@code expires_at} from
 * server time and lazily finalizes overdue sessions/steps at the start
 * of EVERY operation; client timestamps are never read. All state
 * transitions are conditional updates, so concurrent retries (double
 * start, double submit) resolve to one winner and idempotent responses
 * for the losers.</p>
 */
@Service
public class SessionRuntimeService {

    /** Per-step transition allowance added to the session deadline. */
    static final int STEP_ALLOWANCE_SEC = 300;

    /** Session deadline when no step carries a duration. */
    static final int UNTIMED_FALLBACK_HOURS = 48;

    /** Activity gap after which a state read is audited as a resume. */
    private static final Duration RESUME_GAP = Duration.ofMinutes(5);

    private static final List<SessionStatus> LIVE_STATUSES =
            List.of(SessionStatus.READY, SessionStatus.IN_PROGRESS);

    private final AssessmentSessionRepository sessionRepository;
    private final SessionStepRepository stepRepository;
    private final AnswerRepository answerRepository;
    private final InvitationRepository invitationRepository;
    private final ApplicationRepository applicationRepository;
    private final CandidateRepository candidateRepository;
    private final JobRepository jobRepository;
    private final OrganizationRepository organizationRepository;
    private final SessionSnapshotService snapshotService;
    private final SessionContentAssembler contentAssembler;
    private final SessionJsonCodec json;
    private final AuditService auditService;
    private final RateLimiterService rateLimiter;
    private final CurrentContext currentContext;
    private final Clock clock;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public SessionRuntimeService(AssessmentSessionRepository sessionRepository,
            SessionStepRepository stepRepository, AnswerRepository answerRepository,
            InvitationRepository invitationRepository, ApplicationRepository applicationRepository,
            CandidateRepository candidateRepository, JobRepository jobRepository,
            OrganizationRepository organizationRepository, SessionSnapshotService snapshotService,
            SessionContentAssembler contentAssembler, SessionJsonCodec json,
            AuditService auditService, RateLimiterService rateLimiter,
            CurrentContext currentContext, Clock clock) {
        this.sessionRepository = sessionRepository;
        this.stepRepository = stepRepository;
        this.answerRepository = answerRepository;
        this.invitationRepository = invitationRepository;
        this.applicationRepository = applicationRepository;
        this.candidateRepository = candidateRepository;
        this.jobRepository = jobRepository;
        this.organizationRepository = organizationRepository;
        this.snapshotService = snapshotService;
        this.contentAssembler = contentAssembler;
        this.json = json;
        this.auditService = auditService;
        this.rateLimiter = rateLimiter;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    // ------------------------------------------------------------------
    // Public runtime operations (token is the only credential)
    // ------------------------------------------------------------------

    /** Full runtime state; also detects resumes and lazy expirations. */
    @Transactional
    public RuntimeState state(String rawToken, String clientIp) {
        rateLimiter.consume("session-lookup:ip", clientIp, rateLimiter.sessionLookupIpRule());
        Context context = resolve(rawToken);
        LocalDateTime now = LocalDateTime.now(clock);
        context = refreshTimers(context, now);

        if (context.session().getStatus() == SessionStatus.IN_PROGRESS) {
            LocalDateTime lastActivity = context.session().getLastActivityAt();
            if (lastActivity != null && Duration.between(lastActivity, now).compareTo(RESUME_GAP) > 0) {
                auditService.recordEntityEvent(AuditActions.SESSION_RESUMED, null,
                        context.session().getOrgId(), "SESSION",
                        context.session().getPublicId(), Map.of());
            }
            sessionRepository.touch(context.session().getId(), now);
        }
        return buildState(context, now);
    }

    /** READY → IN_PROGRESS: the authoritative timer starts now. Idempotent. */
    @Transactional
    public RuntimeState start(String rawToken) {
        Context context = resolve(rawToken);
        LocalDateTime now = LocalDateTime.now(clock);
        context = refreshTimers(context, now);
        AssessmentSession session = context.session();

        switch (session.getStatus()) {
            case COMPLETED -> throw new ApiException(HttpStatus.CONFLICT,
                    ErrorCodes.SESSION_COMPLETED, "The assessment is already completed.");
            case EXPIRED -> throw new ApiException(HttpStatus.GONE,
                    ErrorCodes.SESSION_EXPIRED, "The assessment deadline has passed.");
            case IN_PROGRESS -> {
                // Retry of a start that already succeeded — same state back.
                return buildState(context, now);
            }
            default -> {
                // READY — proceed.
            }
        }

        LocalDateTime deadline = sessionDeadline(context.steps(), now);
        if (sessionRepository.start(session.getId(), now, deadline) == 0) {
            // Lost the race against a concurrent start — idempotent reload.
            return buildState(reload(context), now);
        }
        SessionStep first = context.steps().get(0);
        stepRepository.unlock(first.getId(), now);
        auditService.recordEntityEvent(AuditActions.SESSION_STARTED, null, session.getOrgId(),
                "SESSION", session.getPublicId(), Map.of("expiresAt", deadline.toString()));
        return buildState(reload(context), now);
    }

    /** AVAILABLE → IN_PROGRESS: the step timer starts server-side. Idempotent. */
    @Transactional
    public RuntimeState startStep(String rawToken, int stepOrder) {
        Context context = resolve(rawToken);
        LocalDateTime now = LocalDateTime.now(clock);
        context = refreshTimers(context, now);
        requireRunning(context.session());

        SessionStep step = requireStep(context, stepOrder);
        switch (step.getStatus()) {
            case IN_PROGRESS -> {
                return buildState(context, now);
            }
            case LOCKED -> throw stepLocked();
            case COMPLETED -> throw stepNotActive("The step is already completed.");
            case EXPIRED -> throw stepExpired();
            default -> {
                // AVAILABLE — proceed.
            }
        }
        LocalDateTime stepDeadline = step.getDurationSec() == null
                ? null : boundedStepDeadline(context.session(), now.plusSeconds(step.getDurationSec()));
        if (stepRepository.start(step.getId(), now, stepDeadline) == 0) {
            return buildState(reload(context), now);
        }
        sessionRepository.touch(context.session().getId(), now);
        auditService.recordEntityEvent(AuditActions.SESSION_STEP_STARTED, null,
                context.session().getOrgId(), "SESSION", context.session().getPublicId(),
                Map.of("step", stepOrder));
        return buildState(reload(context), now);
    }

    /** Idempotent autosave: one answer row per (step, question), upserted. */
    @Transactional
    public SaveAnswerResponse saveAnswer(String rawToken, int stepOrder, String questionPublicId,
            JsonNode payload) {
        Context context = resolve(rawToken);
        LocalDateTime now = LocalDateTime.now(clock);
        context = refreshTimers(context, now);
        requireRunning(context.session());

        SessionStep step = requireStep(context, stepOrder);
        requireStepInProgress(step);

        ResolvedQuestion target = requireQuestionInStep(step, questionPublicId);
        String canonical = contentAssembler.validatePayload(target, payload);
        Answer answer = upsertAnswer(context, step, target, canonical,
                stepOrder, questionPublicId, now);
        return new SaveAnswerResponse(now, answer.getVersionNo());
    }

    /**
     * Authorizes one code execution and confirms the exact source it will
     * run (P8 §14/§25). The session module stays the single authority for
     * candidate identity, ownership and runtime state — the execution
     * module and the runner never re-derive permissions.
     *
     * <p>The submitted source is persisted through the SAME idempotent
     * answer upsert as autosave, so "the latest confirmed source state" and
     * "what the run executed" are one and the same record. Returns every
     * internal reference the orchestrator needs, plus the server-trusted
     * execution spec (bundle ref, limits) that the candidate can never
     * influence.</p>
     */
    @Transactional
    public CodeRunAuthorization authorizeCodeRun(String rawToken, int stepOrder,
            String questionPublicId, String language, String sourceCode) {
        Context context = resolve(rawToken);
        LocalDateTime now = LocalDateTime.now(clock);
        context = refreshTimers(context, now);
        requireRunning(context.session());

        SessionStep step = requireStep(context, stepOrder);
        requireStepInProgress(step);

        ResolvedQuestion target = requireQuestionInStep(step, questionPublicId);
        QuestionType type = target.question().getType();
        if (type != QuestionType.CODE && type != QuestionType.DEBUG) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    ErrorCodes.INVALID_ANSWER_PAYLOAD, "This question does not execute code.");
        }

        ObjectNode payload = JsonNodeFactory.instance.objectNode();
        payload.put("language", language == null ? "" : language);
        payload.put("code", sourceCode == null ? "" : sourceCode);
        String canonical = contentAssembler.validatePayload(target, payload);
        Answer answer = upsertAnswer(context, step, target, canonical,
                stepOrder, questionPublicId, now);

        SessionContentAssembler.CodeExecutionSpec spec =
                contentAssembler.resolveCodeSpec(target, language);
        return new CodeRunAuthorization(context.session().getOrgId(),
                context.session().getId(), context.session().getPublicId(), step.getId(),
                stepOrder, target.question().getId(), questionPublicId,
                target.version().getId(), answer.getId(), spec.language(),
                sourceCode, spec);
    }

    /** Everything the execution orchestrator needs about one approved run. */
    public record CodeRunAuthorization(Long orgId, Long sessionId, String sessionPublicId,
            Long sessionStepId, int stepOrder, Long questionId, String questionPublicId,
            Long questionVersionId, Long answerId, String language, String sourceCode,
            SessionContentAssembler.CodeExecutionSpec spec) {
    }

    /**
     * Ownership resolution for the execution module's READ paths (run
     * polling and history): token → session → step, optionally down to one
     * question. Deliberately does not require the step to still be running —
     * a candidate may read the outcome of their own run right after the step
     * was submitted or timed out. Writes still go through
     * {@link #authorizeCodeRun}.
     */
    @Transactional
    public StepAccess resolveStepAccess(String rawToken, int stepOrder, String questionPublicId) {
        Context context = resolve(rawToken);
        SessionStep step = requireStep(context, stepOrder);
        Long questionId = null;
        if (questionPublicId != null) {
            questionId = requireQuestionInStep(step, questionPublicId).question().getId();
        }
        return new StepAccess(context.session().getOrgId(), context.session().getId(),
                context.session().getPublicId(), step.getId(), questionId);
    }

    /** Resolved ownership references of one step (and optional question). */
    public record StepAccess(Long orgId, Long sessionId, String sessionPublicId, Long stepId,
            Long questionId) {
    }

    /**
     * Session-level ownership resolution for read surfaces outside this
     * module (P9 candidate result): token → session, rate-limited like the
     * state read. The caller decides what the resolved session may see.
     */
    @Transactional(readOnly = true)
    public SessionAccess resolveSessionAccess(String rawToken, String clientIp) {
        rateLimiter.consume("session-lookup:ip", clientIp, rateLimiter.sessionLookupIpRule());
        Context context = resolve(rawToken);
        return new SessionAccess(context.session().getOrgId(), context.session().getId(),
                context.session().getPublicId(), context.session().getStatus());
    }

    /** Resolved ownership references of one session. */
    public record SessionAccess(Long orgId, Long sessionId, String sessionPublicId,
            SessionStatus status) {
    }

    /** Resolves one question of a step by public id, or 404. */
    private ResolvedQuestion requireQuestionInStep(SessionStep step, String questionPublicId) {
        List<QuestionRefDoc> refs = json.readRefs(step.getQuestionRefsJson());
        Map<Long, ResolvedQuestion> resolved = contentAssembler.resolve(refs);
        return resolved.values().stream()
                .filter(candidate -> candidate.question().getPublicId().equals(questionPublicId))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.QUESTION_NOT_IN_STEP,
                        "The question does not belong to this step."));
    }

    /** One answer row per (step, question) — race-safe idempotent upsert. */
    private Answer upsertAnswer(Context context, SessionStep step, ResolvedQuestion target,
            String canonical, int stepOrder, String questionPublicId, LocalDateTime now) {
        Answer answer = answerRepository
                .findBySessionStepIdAndQuestionId(step.getId(), target.question().getId())
                .orElse(null);
        boolean created = false;
        if (answer == null) {
            answer = Answer.create(step.getId(), target.question().getId(),
                    target.version().getId(), target.version().getVersionNo(),
                    target.question().getType().name(), canonical, now);
            try {
                answer = answerRepository.saveAndFlush(answer);
                created = true;
            } catch (DataIntegrityViolationException raceLost) {
                // Concurrent first save of the same question — update the
                // surviving row instead.
                answer = answerRepository
                        .findBySessionStepIdAndQuestionId(step.getId(), target.question().getId())
                        .orElseThrow();
                answer.savePayload(canonical, now);
                answerRepository.save(answer);
            }
        } else {
            answer.savePayload(canonical, now);
            answerRepository.save(answer);
        }
        sessionRepository.touch(context.session().getId(), now);

        if (created) {
            // First save only — periodic autosaves are not audit noise.
            auditService.recordEntityEvent(AuditActions.SESSION_ANSWER_SAVED, null,
                    context.session().getOrgId(), "SESSION", context.session().getPublicId(),
                    Map.of("step", stepOrder, "question", questionPublicId));
        }
        return answer;
    }

    /**
     * Submits the running step: answers freeze, the next step unlocks —
     * or the session completes after the final step. Idempotent: a retry
     * of an already-submitted step returns the current state.
     */
    @Transactional
    public RuntimeState submitStep(String rawToken, int stepOrder) {
        Context context = resolve(rawToken);
        LocalDateTime now = LocalDateTime.now(clock);
        context = refreshTimers(context, now);
        requireRunning(context.session());

        SessionStep step = requireStep(context, stepOrder);
        switch (step.getStatus()) {
            case COMPLETED -> {
                return buildState(context, now);
            }
            case LOCKED -> throw stepLocked();
            case AVAILABLE -> throw stepNotActive("Start the step before submitting it.");
            case EXPIRED -> throw stepExpired();
            default -> {
                // IN_PROGRESS — proceed.
            }
        }
        if (stepRepository.complete(step.getId(), now) == 0) {
            return buildState(reload(context), now);
        }
        int answered = freezeAnswers(step.getId(), now);
        auditService.recordEntityEvent(AuditActions.SESSION_STEP_SUBMITTED, null,
                context.session().getOrgId(), "SESSION", context.session().getPublicId(),
                Map.of("step", stepOrder, "answeredQuestions", answered));

        advanceAfter(context, step, now);
        return buildState(reload(context), now);
    }

    /**
     * Explicit completion — a retry-safe no-op once the session is
     * COMPLETED. Only valid when every step is terminal (the normal path
     * completes the session inside the last step's submit).
     */
    @Transactional
    public RuntimeState complete(String rawToken) {
        Context context = resolve(rawToken);
        LocalDateTime now = LocalDateTime.now(clock);
        context = refreshTimers(context, now);
        AssessmentSession session = context.session();

        if (session.getStatus() == SessionStatus.COMPLETED) {
            return buildState(context, now);
        }
        if (session.getStatus() == SessionStatus.EXPIRED) {
            throw new ApiException(HttpStatus.GONE, ErrorCodes.SESSION_EXPIRED,
                    "The assessment deadline has passed.");
        }
        boolean allTerminal = context.steps().stream()
                .allMatch(step -> step.getStatus().isTerminal());
        if (session.getStatus() != SessionStatus.IN_PROGRESS || !allTerminal) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "The assessment still has steps to finish.");
        }
        completeSession(context, now, "explicit");
        return buildState(reload(context), now);
    }

    // ------------------------------------------------------------------
    // Recruiter inspection (tenant-scoped; called by the admin controller)
    // ------------------------------------------------------------------

    /** Session of one application in the caller's organization, or 404. */
    @Transactional(readOnly = true)
    public SessionInspection inspect(String applicationPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        Application application = applicationRepository
                .findByPublicIdAndOrgId(applicationPublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND,
                        "The application does not exist in this organization."));
        AssessmentSession session = sessionRepository
                .findByApplicationIdAndOrgId(application.getId(), orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND,
                        "No assessment session exists for this application."));
        List<SessionStep> steps = stepRepository.findBySessionIdOrderByStepOrderAsc(session.getId());
        Map<Long, List<Answer>> answers = answerRepository
                .findBySessionStepIdIn(steps.stream().map(SessionStep::getId).toList())
                .stream().collect(java.util.stream.Collectors.groupingBy(Answer::getSessionStepId));
        return new SessionInspection(session, application, steps, answers,
                LocalDateTime.now(clock));
    }

    /** Raw inspection data handed to the admin controller for mapping. */
    public record SessionInspection(AssessmentSession session, Application application,
            List<SessionStep> steps, Map<Long, List<Answer>> answersByStep, LocalDateTime now) {

        public SessionInspection {
            steps = List.copyOf(steps);
            answersByStep = Map.copyOf(answersByStep);
        }
    }

    /** Question count of one step (frozen refs). */
    public int questionCount(SessionStep step) {
        return json.readRefs(step.getQuestionRefsJson()).size();
    }

    // ------------------------------------------------------------------
    // Resolution & timers
    // ------------------------------------------------------------------

    private record Context(Invitation invitation, Application application,
            AssessmentSession session, List<SessionStep> steps) {
    }

    /**
     * hash(token) → invitation → application → session. The invitation
     * must be CONSUMED (accepted) and the application still ACCEPTED;
     * anything else maps to the same errors the invitation surface uses,
     * without existence hints for unknown tokens.
     */
    private Context resolve(String rawToken) {
        Invitation invitation = invitationRepository
                .findByTokenHash(InvitationTokens.hash(rawToken))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND, "That assessment is not available."));

        LocalDateTime now = LocalDateTime.now(clock);
        InvitationStatus effective = invitation.effectiveStatus(now);
        if (effective == InvitationStatus.REVOKED) {
            throw new ApiException(HttpStatus.GONE, ErrorCodes.INVITATION_REVOKED,
                    "This invitation is no longer active.");
        }
        if (effective != InvitationStatus.CONSUMED) {
            // Not accepted yet (active or expired-before-acceptance): the
            // runtime only exists after acceptance.
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.SESSION_NOT_READY,
                    "Accept your invitation before starting the assessment.");
        }

        Application application = applicationRepository.findById(invitation.getApplicationId())
                .orElseThrow(() -> new IllegalStateException("Invitation without application."));
        if (application.getStatus() != ApplicationStatus.ACCEPTED) {
            throw new ApiException(HttpStatus.GONE, ErrorCodes.INVITATION_REVOKED,
                    "This assessment is no longer available.");
        }

        AssessmentSession session = sessionRepository.findByApplicationId(application.getId())
                .or(() -> snapshotService.ensureSession(application, invitation))
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                        ErrorCodes.SESSION_NOT_READY,
                        "Your assessment is not ready yet. Please try again later."));
        List<SessionStep> steps = stepRepository.findBySessionIdOrderByStepOrderAsc(session.getId());
        return new Context(invitation, application, session, steps);
    }

    private Context reload(Context context) {
        AssessmentSession session =
                sessionRepository.findById(context.session().getId()).orElseThrow();
        List<SessionStep> steps = stepRepository.findBySessionIdOrderByStepOrderAsc(session.getId());
        return new Context(context.invitation(), context.application(), session, steps);
    }

    /**
     * Lazy timer enforcement before every operation: an overdue session
     * expires (terminal), an overdue running step is finalized with its
     * saved answers and the runtime advances — completing the session
     * when the last step timed out.
     */
    private Context refreshTimers(Context context, LocalDateTime now) {
        AssessmentSession session = context.session();
        if (session.isDeadlinePassed(now)) {
            if (sessionRepository.expire(session.getId(), LIVE_STATUSES, now) > 0) {
                stepRepository.expireAllLive(session.getId(), now);
                context.steps().stream()
                        .filter(step -> step.getStatus() == SessionStepStatus.IN_PROGRESS)
                        .forEach(step -> freezeAnswers(step.getId(), now));
                auditService.recordEntityEvent(AuditActions.SESSION_EXPIRED, null,
                        session.getOrgId(), "SESSION", session.getPublicId(), Map.of());
            }
            return reload(context);
        }

        SessionStep overdue = context.steps().stream()
                .filter(step -> step.isDeadlinePassed(now))
                .findFirst().orElse(null);
        if (overdue != null && stepRepository.expire(overdue.getId(), now) > 0) {
            freezeAnswers(overdue.getId(), now);
            advanceAfter(context, overdue, now);
            return reload(context);
        }
        return context;
    }

    /** Unlocks the next step, or completes the session after the last one. */
    private void advanceAfter(Context context, SessionStep finished, LocalDateTime now) {
        SessionStep next = context.steps().stream()
                .filter(step -> step.getStepOrder() == finished.getStepOrder() + 1)
                .findFirst().orElse(null);
        if (next != null) {
            stepRepository.unlock(next.getId(), now);
        } else {
            completeSession(context, now, "lastStepFinished");
        }
    }

    private void completeSession(Context context, LocalDateTime now, String reason) {
        if (sessionRepository.complete(context.session().getId(), now) > 0) {
            auditService.recordEntityEvent(AuditActions.SESSION_COMPLETED, null,
                    context.session().getOrgId(), "SESSION", context.session().getPublicId(),
                    Map.of("reason", reason));
        }
    }

    /** Freezes every answer of a finished step; returns how many exist. */
    private int freezeAnswers(Long stepId, LocalDateTime now) {
        List<Answer> answers = answerRepository.findBySessionStepId(stepId);
        answers.forEach(answer -> answer.freeze(now));
        answerRepository.saveAll(answers);
        return answers.size();
    }

    /**
     * Authoritative session deadline: the sum of configured step
     * durations plus a fixed per-step transition allowance — or a 48h
     * fallback when no step is timed. Deterministic and server-derived.
     */
    private LocalDateTime sessionDeadline(List<SessionStep> steps, LocalDateTime start) {
        int timed = steps.stream()
                .map(SessionStep::getDurationSec)
                .filter(Objects::nonNull)
                .mapToInt(Integer::intValue)
                .sum();
        if (timed == 0) {
            return start.plusHours(UNTIMED_FALLBACK_HOURS);
        }
        return start.plusSeconds(timed + (long) STEP_ALLOWANCE_SEC * steps.size());
    }

    /** A step deadline can never outlive the session deadline. */
    private LocalDateTime boundedStepDeadline(AssessmentSession session, LocalDateTime candidate) {
        LocalDateTime sessionDeadline = session.getExpiresAt();
        if (sessionDeadline != null && candidate.isAfter(sessionDeadline)) {
            return sessionDeadline;
        }
        return candidate;
    }

    // ------------------------------------------------------------------
    // Guards
    // ------------------------------------------------------------------

    private void requireRunning(AssessmentSession session) {
        switch (session.getStatus()) {
            case READY -> throw new ApiException(HttpStatus.CONFLICT,
                    ErrorCodes.SESSION_NOT_STARTED, "Start the assessment first.");
            case COMPLETED -> throw new ApiException(HttpStatus.CONFLICT,
                    ErrorCodes.SESSION_COMPLETED, "The assessment is already completed.");
            case EXPIRED -> throw new ApiException(HttpStatus.GONE,
                    ErrorCodes.SESSION_EXPIRED, "The assessment deadline has passed.");
            default -> {
                // IN_PROGRESS — fine.
            }
        }
    }

    private SessionStep requireStep(Context context, int stepOrder) {
        return context.steps().stream()
                .filter(step -> step.getStepOrder() == stepOrder)
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND, "The step does not exist."));
    }

    private void requireStepInProgress(SessionStep step) {
        switch (step.getStatus()) {
            case LOCKED -> throw stepLocked();
            case AVAILABLE -> throw stepNotActive("Start the step before answering.");
            case COMPLETED -> throw stepNotActive("The step is already submitted.");
            case EXPIRED -> throw stepExpired();
            default -> {
                // IN_PROGRESS — fine.
            }
        }
    }

    private ApiException stepLocked() {
        return new ApiException(HttpStatus.CONFLICT, ErrorCodes.STEP_LOCKED,
                "The step is not reachable yet.");
    }

    private ApiException stepNotActive(String message) {
        return new ApiException(HttpStatus.CONFLICT, ErrorCodes.STEP_NOT_ACTIVE, message);
    }

    private ApiException stepExpired() {
        return new ApiException(HttpStatus.GONE, ErrorCodes.STEP_EXPIRED,
                "The step time is over.");
    }

    // ------------------------------------------------------------------
    // State assembly
    // ------------------------------------------------------------------

    private RuntimeState buildState(Context context, LocalDateTime now) {
        AssessmentSession session = context.session();
        Candidate candidate = candidateRepository.findById(context.application().getCandidateId())
                .orElseThrow(() -> new IllegalStateException("Application without candidate."));
        Job job = jobRepository.findById(context.application().getJobId())
                .orElseThrow(() -> new IllegalStateException("Application without job."));
        Organization organization =
                organizationRepository.findById(session.getOrgId()).orElse(null);

        List<StepSummary> summaries = context.steps().stream()
                .map(step -> new StepSummary(step.getStepOrder(), step.getTitle(), step.getType(),
                        step.getDurationSec(), step.getStatus().name(), questionCount(step)))
                .toList();
        int completedSteps = (int) context.steps().stream()
                .filter(step -> step.getStatus().isTerminal()).count();

        SessionStep current = context.steps().stream()
                .filter(step -> step.getStatus() == SessionStepStatus.IN_PROGRESS
                        || step.getStatus() == SessionStepStatus.AVAILABLE)
                .findFirst().orElse(null);

        StepDetail detail = null;
        if (current != null) {
            detail = new StepDetail(current.getStepOrder(), current.getTitle(), current.getType(),
                    current.getDurationSec(), current.getStatus().name(), current.getStartedAt(),
                    current.getExpiresAt(),
                    current.getStatus() == SessionStepStatus.IN_PROGRESS
                            ? questionViews(current) : null);
        }

        return new RuntimeState(session.getStatus().name(), job.getTitle(),
                organization == null ? null : organization.getName(), candidate.getFullName(),
                now, session.getStartedAt(), session.getExpiresAt(), session.getCompletedAt(),
                context.steps().size(), completedSteps,
                current == null ? null : current.getStepOrder(), summaries, detail);
    }

    /** Candidate-safe question views of a running step, with saved answers. */
    private List<com.acadelys.aia.session.api.dto.SessionRuntimeDtos.QuestionView> questionViews(
            SessionStep step) {
        List<QuestionRefDoc> refs = json.readRefs(step.getQuestionRefsJson());
        Map<Long, ResolvedQuestion> resolved = contentAssembler.resolve(refs);
        Map<Long, Answer> answers = answerRepository.findBySessionStepId(step.getId()).stream()
                .collect(java.util.stream.Collectors.toMap(Answer::getQuestionId,
                        java.util.function.Function.identity()));
        return refs.stream()
                .sorted(java.util.Comparator.comparingInt(QuestionRefDoc::orderIdx))
                .map(ref -> resolved.get(ref.questionId()))
                .filter(Objects::nonNull)
                .map(question -> contentAssembler.toView(question,
                        answers.get(question.question().getId())))
                .toList();
    }
}
