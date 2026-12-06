package com.acadelys.aia.workspace.application;

import com.acadelys.aia.candidate.application.ApplicationService;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.candidate.infrastructure.InvitationRepository;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.common.security.port.UserDirectory;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.scoring.domain.ManualEvaluation;
import com.acadelys.aia.scoring.domain.ScoreOverride;
import com.acadelys.aia.scoring.domain.ScoreResult;
import com.acadelys.aia.scoring.infrastructure.ManualEvaluationRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreOverrideRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreResultRepository;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.domain.SessionStatus;
import com.acadelys.aia.session.infrastructure.AssessmentSessionRepository;
import com.acadelys.aia.workspace.api.dto.WorkspaceDtos;
import com.acadelys.aia.workspace.domain.ApplicationDecision;
import com.acadelys.aia.workspace.domain.ApplicationNote;
import com.acadelys.aia.workspace.infrastructure.ApplicationDecisionRepository;
import com.acadelys.aia.workspace.infrastructure.ApplicationNoteRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The application timeline (P10 §23): a merged, chronologic view over REAL
 * persisted records — the audit trail of the application row, invitations,
 * the assessment session, immutable score results, manual evaluations,
 * verdict overrides, decisions and notes. Nothing is fabricated and no
 * second event store is introduced; deleting this service would lose no
 * data.
 */
@Service
public class TimelineService {

    private final ApplicationService applicationService;
    private final AuditLogRepository auditLogRepository;
    private final InvitationRepository invitationRepository;
    private final AssessmentSessionRepository sessionRepository;
    private final ScoreResultRepository scoreResultRepository;
    private final ManualEvaluationRepository manualEvaluationRepository;
    private final ScoreOverrideRepository scoreOverrideRepository;
    private final QuestionVersionRepository questionVersionRepository;
    private final ApplicationDecisionRepository decisionRepository;
    private final ApplicationNoteRepository noteRepository;
    private final UserDirectory userDirectory;
    private final ObjectMapper objectMapper;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public TimelineService(ApplicationService applicationService,
            AuditLogRepository auditLogRepository, InvitationRepository invitationRepository,
            AssessmentSessionRepository sessionRepository,
            ScoreResultRepository scoreResultRepository,
            ManualEvaluationRepository manualEvaluationRepository,
            ScoreOverrideRepository scoreOverrideRepository,
            QuestionVersionRepository questionVersionRepository,
            ApplicationDecisionRepository decisionRepository,
            ApplicationNoteRepository noteRepository, UserDirectory userDirectory,
            ObjectMapper objectMapper) {
        this.applicationService = applicationService;
        this.auditLogRepository = auditLogRepository;
        this.invitationRepository = invitationRepository;
        this.sessionRepository = sessionRepository;
        this.scoreResultRepository = scoreResultRepository;
        this.manualEvaluationRepository = manualEvaluationRepository;
        this.scoreOverrideRepository = scoreOverrideRepository;
        this.questionVersionRepository = questionVersionRepository;
        this.decisionRepository = decisionRepository;
        this.noteRepository = noteRepository;
        this.userDirectory = userDirectory;
        this.objectMapper = objectMapper;
    }

    /** All real events of one application, newest first. */
    @Transactional(readOnly = true)
    public List<WorkspaceDtos.TimelineEvent> timeline(String applicationPublicId) {
        Application application = applicationService.requireApplication(applicationPublicId);

        List<Event> events = new ArrayList<>();
        Set<Long> userIds = new HashSet<>();

        collectApplicationEvents(application, events, userIds);
        collectInvitationEvents(application, events, userIds);
        AssessmentSession session =
                sessionRepository.findByApplicationId(application.getId()).orElse(null);
        collectSessionEvents(session, events);
        collectScoreEvents(application, session, events, userIds);
        collectDecisionEvents(application, events, userIds);
        collectNoteEvents(application, events, userIds);

        Map<Long, UserDirectory.UserView> users = userDirectory.usersByIds(userIds);
        return events.stream()
                .filter(event -> event.at() != null)
                .sorted(Comparator.comparing(Event::at).reversed())
                .map(event -> new WorkspaceDtos.TimelineEvent(event.type(), event.summary(),
                        event.detail(), nameOf(users, event.actorUserId()), event.at()))
                .toList();
    }

    /** Internal accumulator before actor-name resolution. */
    private record Event(String type, String summary, String detail, Long actorUserId,
            LocalDateTime at) {
    }

    private void collectApplicationEvents(Application application, List<Event> events,
            Set<Long> userIds) {
        List<AuditLog> trail = auditLogRepository.findByOrgIdAndEntityTypeAndEntityIdOrderByIdAsc(
                application.getOrgId(), "APPLICATION", application.getPublicId());
        boolean createdSeen = false;
        for (AuditLog log : trail) {
            if (AuditActions.APPLICATION_CREATED.equals(log.getAction())) {
                createdSeen = true;
                addUser(userIds, log.getActorUserId());
                events.add(new Event("APPLICATION_CREATED", "Application created", null,
                        log.getActorUserId(), log.getCreatedAt()));
            } else if (AuditActions.APPLICATION_STATUS_CHANGED.equals(log.getAction())) {
                addUser(userIds, log.getActorUserId());
                events.add(new Event("STATUS_CHANGED", "Application status changed",
                        statusChangeDetail(log.getMetadataJson()), log.getActorUserId(),
                        log.getCreatedAt()));
            }
        }
        if (!createdSeen) {
            // The row itself is the source of truth when no audit row exists.
            events.add(new Event("APPLICATION_CREATED", "Application created", null, null,
                    application.getCreatedAt()));
        }
    }

    private void collectInvitationEvents(Application application, List<Event> events,
            Set<Long> userIds) {
        for (Invitation invitation
                : invitationRepository.findByApplicationIdOrderByIdDesc(application.getId())) {
            addUser(userIds, invitation.getCreatedBy());
            events.add(new Event("INVITATION_SENT", "Invitation sent", null,
                    invitation.getCreatedBy(), invitation.getCreatedAt()));
            if (invitation.getConsumedAt() != null) {
                events.add(new Event("INVITATION_ACCEPTED", "Invitation accepted by candidate",
                        null, null, invitation.getConsumedAt()));
            }
            if (invitation.getRevokedAt() != null) {
                events.add(new Event("INVITATION_REVOKED", "Invitation revoked", null, null,
                        invitation.getRevokedAt()));
            }
        }
    }

    private void collectSessionEvents(AssessmentSession session, List<Event> events) {
        if (session == null) {
            return;
        }
        if (session.getStartedAt() != null) {
            events.add(new Event("ASSESSMENT_STARTED", "Assessment started", null, null,
                    session.getStartedAt()));
        }
        if (session.getCompletedAt() != null) {
            events.add(new Event("ASSESSMENT_COMPLETED", "Assessment completed", null, null,
                    session.getCompletedAt()));
        }
        if (session.getStatus() == SessionStatus.EXPIRED) {
            events.add(new Event("ASSESSMENT_EXPIRED", "Assessment expired", null, null,
                    session.getExpiresAt() == null ? session.getUpdatedAt()
                            : session.getExpiresAt()));
        }
    }

    private void collectScoreEvents(Application application, AssessmentSession session,
            List<Event> events, Set<Long> userIds) {
        List<ScoreResult> results =
                scoreResultRepository.findByApplicationIdOrderByIdAsc(application.getId());
        for (int i = 0; i < results.size(); i++) {
            ScoreResult result = results.get(i);
            addUser(userIds, result.getCalculatedBy());
            events.add(new Event(i == 0 ? "SCORE_CALCULATED" : "SCORE_RECALCULATED",
                    i == 0 ? "Score calculated" : "Score recalculated",
                    scoreDetail(result), result.getCalculatedBy(), result.getCreatedAt()));
            scoreOverrideRepository.findByScoreResultId(result.getId())
                    .ifPresent(override -> {
                        addUser(userIds, override.getActorUserId());
                        events.add(new Event("VERDICT_OVERRIDDEN", "Verdict overridden",
                                overrideDetail(override), override.getActorUserId(),
                                override.getCreatedAt()));
                    });
        }
        if (session != null) {
            List<ManualEvaluation> evaluations =
                    manualEvaluationRepository.findBySessionId(session.getId());
            Map<Long, QuestionVersion> versions = questionVersionRepository
                    .findAllById(evaluations.stream()
                            .map(ManualEvaluation::getQuestionVersionId).distinct().toList())
                    .stream()
                    .collect(Collectors.toMap(QuestionVersion::getId, Function.identity()));
            for (ManualEvaluation evaluation : evaluations) {
                addUser(userIds, evaluation.getReviewerUserId());
                QuestionVersion version = versions.get(evaluation.getQuestionVersionId());
                events.add(new Event("MANUAL_EVALUATION", "Manual evaluation saved",
                        (version == null ? "Question" : version.getTitle())
                                + " — " + evaluation.getPercent() + "%",
                        evaluation.getReviewerUserId(),
                        evaluation.getUpdatedAt() == null ? evaluation.getCreatedAt()
                                : evaluation.getUpdatedAt()));
            }
        }
    }

    private void collectDecisionEvents(Application application, List<Event> events,
            Set<Long> userIds) {
        for (ApplicationDecision decision
                : decisionRepository.findByApplicationIdOrderByIdDesc(application.getId())) {
            addUser(userIds, decision.getActorUserId());
            events.add(new Event("DECISION_MADE", "Decision: " + decision.getDecision().name(),
                    decision.getReason(), decision.getActorUserId(), decision.getCreatedAt()));
        }
    }

    private void collectNoteEvents(Application application, List<Event> events,
            Set<Long> userIds) {
        for (ApplicationNote note
                : noteRepository.findByApplicationIdOrderByIdDesc(application.getId())) {
            addUser(userIds, note.getAuthorUserId());
            events.add(new Event("NOTE_ADDED", "Note added", null, note.getAuthorUserId(),
                    note.getCreatedAt()));
        }
    }

    private String statusChangeDetail(String metadataJson) {
        if (metadataJson == null) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(metadataJson);
            String from = node.path("from").asText(null);
            String to = node.path("to").asText(null);
            return from == null || to == null ? null : from + " → " + to;
        } catch (com.fasterxml.jackson.core.JacksonException exception) {
            return null;
        }
    }

    private static String scoreDetail(ScoreResult result) {
        if (result.getTotalPercent() == null) {
            return result.getStatus().name();
        }
        String verdict = result.getVerdict() == null ? result.getStatus().name()
                : result.getVerdict().name();
        return result.getTotalPercent() + "% — " + verdict;
    }

    private static String overrideDetail(ScoreOverride override) {
        return override.getOriginalVerdict().name() + " → " + override.getNewVerdict().name();
    }

    private static void addUser(Set<Long> userIds, Long userId) {
        if (userId != null) {
            userIds.add(userId);
        }
    }

    private static String nameOf(Map<Long, UserDirectory.UserView> users, Long userId) {
        if (userId == null) {
            return null;
        }
        UserDirectory.UserView user = users.get(userId);
        return user == null ? null : user.fullName();
    }
}
