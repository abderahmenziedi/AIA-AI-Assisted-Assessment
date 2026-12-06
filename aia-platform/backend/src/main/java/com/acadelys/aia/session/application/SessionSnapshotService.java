package com.acadelys.aia.session.application;

import com.acadelys.aia.candidate.application.AssessmentSessionPort;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.job.domain.PipelineStep;
import com.acadelys.aia.job.infrastructure.PipelineRepository;
import com.acadelys.aia.job.infrastructure.PipelineStepRepository;
import com.acadelys.aia.question.application.QuestionJsonCodec;
import com.acadelys.aia.question.domain.PipelineStepQuestion;
import com.acadelys.aia.question.domain.QuestionSelectionMode;
import com.acadelys.aia.question.infrastructure.PipelineStepQuestionRepository;
import com.acadelys.aia.session.application.SessionJsonCodec.QuestionRefDoc;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.domain.SessionStep;
import com.acadelys.aia.session.infrastructure.AssessmentSessionRepository;
import com.acadelys.aia.session.infrastructure.SessionStepRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Session creation = pipeline snapshot (architecture doc §13, phase brief
 * §7/§10/§24/§25).
 *
 * <p>Strategy: the session pins the job's ACTIVE pipeline version at
 * acceptance time; every step is copied into a {@link SessionStep} row
 * (order, type, title, duration, config) together with the frozen
 * resolution of its question selection. FIXED selections copy the pinned
 * version references as-is; POOL selections draw {@code poolSize}
 * questions ONCE with a CSPRNG and freeze the draw. Since published
 * question versions and pipeline versions are both immutable, nothing a
 * recruiter edits afterwards can reach a created session.</p>
 *
 * <p>One session per application, enforced by the DB unique constraint —
 * a lost creation race falls back to the surviving row.</p>
 */
@Service
public class SessionSnapshotService implements AssessmentSessionPort {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AssessmentSessionRepository sessionRepository;
    private final SessionStepRepository stepRepository;
    private final PipelineRepository pipelineRepository;
    private final PipelineStepRepository pipelineStepRepository;
    private final PipelineStepQuestionRepository bindingRepository;
    private final QuestionJsonCodec questionJson;
    private final SessionJsonCodec sessionJson;
    private final AuditService auditService;
    private final Clock clock;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public SessionSnapshotService(AssessmentSessionRepository sessionRepository,
            SessionStepRepository stepRepository, PipelineRepository pipelineRepository,
            PipelineStepRepository pipelineStepRepository,
            PipelineStepQuestionRepository bindingRepository, QuestionJsonCodec questionJson,
            SessionJsonCodec sessionJson, AuditService auditService, Clock clock) {
        this.sessionRepository = sessionRepository;
        this.stepRepository = stepRepository;
        this.pipelineRepository = pipelineRepository;
        this.pipelineStepRepository = pipelineStepRepository;
        this.bindingRepository = bindingRepository;
        this.questionJson = questionJson;
        this.sessionJson = sessionJson;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional
    public boolean onInvitationAccepted(Application application, Invitation invitation) {
        return ensureSession(application, invitation).isPresent();
    }

    /**
     * Idempotent creation: returns the existing session or snapshots a
     * new one when the job has an active pipeline version with steps.
     * Empty when no assessment is configured (accept still succeeds —
     * the recruiter can activate a pipeline later, and the runtime will
     * create the session on first access).
     */
    @Transactional
    public Optional<AssessmentSession> ensureSession(Application application, Invitation invitation) {
        Optional<AssessmentSession> existing =
                sessionRepository.findByApplicationId(application.getId());
        if (existing.isPresent()) {
            return existing;
        }

        Long activeVersionId = pipelineRepository
                .findByJobIdAndOrgId(application.getJobId(), application.getOrgId())
                .map(pipeline -> pipeline.getActiveVersionId())
                .orElse(null);
        if (activeVersionId == null) {
            return Optional.empty();
        }
        List<PipelineStep> pipelineSteps =
                pipelineStepRepository.findByPipelineVersionIdOrderByOrderIdxAsc(activeVersionId);
        if (pipelineSteps.isEmpty()) {
            return Optional.empty();
        }

        LocalDateTime now = LocalDateTime.now(clock);
        AssessmentSession session = AssessmentSession.create(UlidCreator.getUlid().toString(),
                application.getOrgId(), application.getId(), invitation.getId(),
                activeVersionId, now);
        try {
            session = sessionRepository.saveAndFlush(session);
        } catch (DataIntegrityViolationException raceLost) {
            // Unique(application_id): a concurrent acceptance path created
            // the session first — reuse it.
            return sessionRepository.findByApplicationId(application.getId());
        }

        List<SessionStep> steps = new ArrayList<>(pipelineSteps.size());
        int order = 1;
        for (PipelineStep pipelineStep : pipelineSteps) {
            steps.add(SessionStep.snapshot(session.getId(), pipelineStep.getId(), order++,
                    pipelineStep.getType().name(), pipelineStep.getTitle(),
                    pipelineStep.getDurationSec(), pipelineStep.getConfigJson(),
                    frozenQuestionRefs(pipelineStep), now));
        }
        stepRepository.saveAll(steps);

        auditService.recordEntityEvent(AuditActions.SESSION_CREATED, null, session.getOrgId(),
                "SESSION", session.getPublicId(), Map.of(
                        "application", application.getPublicId(),
                        "invitation", invitation.getPublicId(),
                        "steps", steps.size()));
        return Optional.of(session);
    }

    /**
     * Resolves one step's question selection into the immutable reference
     * list. POOL mode draws {@code poolSize} distinct questions once,
     * preserving the recruiter-defined relative order of the drawn set.
     */
    private String frozenQuestionRefs(PipelineStep pipelineStep) {
        List<PipelineStepQuestion> bindings = bindingRepository
                .findByPipelineVersionStepIdOrderByOrderIdxAsc(pipelineStep.getId());
        if (bindings.isEmpty()) {
            return null;
        }
        QuestionJsonCodec.SelectionConfigDoc config =
                questionJson.readSelectionConfig(pipelineStep.getQuestionSelectionJson());

        List<PipelineStepQuestion> selected = bindings;
        if (config.mode() == QuestionSelectionMode.POOL && config.poolSize() != null
                && config.poolSize() < bindings.size()) {
            List<PipelineStepQuestion> shuffled = new ArrayList<>(bindings);
            for (int i = shuffled.size() - 1; i > 0; i--) {
                int j = RANDOM.nextInt(i + 1);
                PipelineStepQuestion tmp = shuffled.get(i);
                shuffled.set(i, shuffled.get(j));
                shuffled.set(j, tmp);
            }
            selected = shuffled.subList(0, config.poolSize()).stream()
                    .sorted(Comparator.comparingInt(PipelineStepQuestion::getOrderIdx))
                    .toList();
        }

        List<QuestionRefDoc> refs = new ArrayList<>(selected.size());
        for (int index = 0; index < selected.size(); index++) {
            PipelineStepQuestion binding = selected.get(index);
            refs.add(new QuestionRefDoc(binding.getQuestionId(),
                    binding.getQuestionVersionId(), index));
        }
        return sessionJson.writeRefs(refs);
    }
}
