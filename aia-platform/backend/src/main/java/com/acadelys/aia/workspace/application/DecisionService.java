package com.acadelys.aia.workspace.application;

import com.acadelys.aia.candidate.application.ApplicationService;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.security.port.UserDirectory;
import com.acadelys.aia.scoring.domain.ScoreResult;
import com.acadelys.aia.scoring.domain.ScoreResultStatus;
import com.acadelys.aia.scoring.infrastructure.ScoreResultRepository;
import com.acadelys.aia.workspace.api.dto.WorkspaceDtos;
import com.acadelys.aia.workspace.domain.ApplicationDecision;
import com.acadelys.aia.workspace.domain.DecisionType;
import com.acadelys.aia.workspace.infrastructure.ApplicationDecisionRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hiring decisions (P10 §19–§22). Append-only by construction: recording a
 * decision INSERTS a history row; nothing is ever updated or deleted, and
 * the current decision is derived as the latest row. Guard rails:
 *
 * <ul>
 *   <li>NO_HIRE always requires an explicit reason (422).</li>
 *   <li>A score in MANUAL_REVIEW_REQUIRED blocks any decision (409) —
 *       evidence first, verdict second, decision last.</li>
 *   <li>{@code expectedCurrent} is an optimistic guard: when the decision
 *       the recruiter was looking at no longer matches reality, the call
 *       fails with 409 DECISION_CONFLICT instead of silently stacking a
 *       decision on top of a state the recruiter never saw.</li>
 * </ul>
 */
@Service
public class DecisionService {

    private final ApplicationDecisionRepository decisionRepository;
    private final ScoreResultRepository scoreResultRepository;
    private final ApplicationService applicationService;
    private final UserDirectory userDirectory;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    public DecisionService(ApplicationDecisionRepository decisionRepository,
            ScoreResultRepository scoreResultRepository, ApplicationService applicationService,
            UserDirectory userDirectory, AuditService auditService, CurrentContext currentContext,
            Clock clock) {
        this.decisionRepository = decisionRepository;
        this.scoreResultRepository = scoreResultRepository;
        this.applicationService = applicationService;
        this.userDirectory = userDirectory;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /** Full decision history of the application, newest first. */
    @Transactional(readOnly = true)
    public List<WorkspaceDtos.DecisionView> history(String applicationPublicId) {
        Application application = applicationService.requireApplication(applicationPublicId);
        List<ApplicationDecision> decisions =
                decisionRepository.findByApplicationIdOrderByIdDesc(application.getId());
        Map<Long, UserDirectory.UserView> actors = userDirectory.usersByIds(
                decisions.stream().map(ApplicationDecision::getActorUserId).distinct().toList());
        return decisions.stream().map(decision -> toView(decision, actors)).toList();
    }

    /** Records a new decision and returns the updated history (newest first). */
    @Transactional
    public List<WorkspaceDtos.DecisionView> decide(String applicationPublicId,
            WorkspaceDtos.DecisionRequest request) {
        Application application = applicationService.requireApplication(applicationPublicId);
        Long userId = currentContext.requireUser().id();

        String reason = normalize(request.reason());
        if (request.decision() == DecisionType.NO_HIRE && reason == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    ErrorCodes.DECISION_REASON_REQUIRED,
                    "Rejecting a candidate requires an explicit reason.");
        }

        requireEvaluationsComplete(application);

        ApplicationDecision current = decisionRepository
                .findFirstByApplicationIdOrderByIdDesc(application.getId()).orElse(null);
        checkOptimisticGuard(request.expectedCurrent(), current);
        if (current != null && current.getDecision() == request.decision()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.DECISION_CONFLICT,
                    request.decision() + " is already the current decision.");
        }

        decisionRepository.save(ApplicationDecision.record(
                UlidCreator.getUlid().toString(), application.getOrgId(), application.getId(),
                request.decision(), reason, userId, LocalDateTime.now(clock)));

        // The decision value is auditable metadata; the free-text reason is
        // recruiter-internal and stays out of the audit trail.
        auditService.recordEntityEvent(AuditActions.APPLICATION_DECISION_MADE, userId,
                application.getOrgId(), "APPLICATION", application.getPublicId(),
                Map.of("decision", request.decision().name(),
                        "previous", current == null ? "NONE" : current.getDecision().name()));

        return history(applicationPublicId);
    }

    /**
     * The decision-availability state shared by the workspace view: a
     * score currently in manual review blocks new decisions.
     */
    @Transactional(readOnly = true)
    public WorkspaceDtos.DecisionState state(Application application) {
        ApplicationDecision current = decisionRepository
                .findFirstByApplicationIdOrderByIdDesc(application.getId()).orElse(null);
        WorkspaceDtos.DecisionView view = current == null ? null
                : toView(current, userDirectory.usersByIds(List.of(current.getActorUserId())));
        String blockedReason = blockedReason(application);
        return new WorkspaceDtos.DecisionState(view, blockedReason != null, blockedReason);
    }

    private void requireEvaluationsComplete(Application application) {
        String blockedReason = blockedReason(application);
        if (blockedReason != null) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.DECISION_BLOCKED,
                    blockedReason);
        }
    }

    private String blockedReason(Application application) {
        ScoreResult latest = scoreResultRepository
                .findFirstByApplicationIdOrderByIdDesc(application.getId()).orElse(null);
        if (latest != null && latest.getStatus() == ScoreResultStatus.MANUAL_REVIEW_REQUIRED) {
            return "Decision unavailable until required evaluations are completed.";
        }
        return null;
    }

    private void checkOptimisticGuard(String expectedCurrent, ApplicationDecision current) {
        if (expectedCurrent == null || expectedCurrent.isBlank()) {
            return;
        }
        String actual = current == null ? "NONE" : current.getDecision().name();
        if (!actual.equals(expectedCurrent.trim().toUpperCase(java.util.Locale.ROOT))) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.DECISION_CONFLICT,
                    "The decision changed while you were reviewing — reload and decide again.");
        }
    }

    private WorkspaceDtos.DecisionView toView(ApplicationDecision decision,
            Map<Long, UserDirectory.UserView> actors) {
        UserDirectory.UserView actor = actors.get(decision.getActorUserId());
        return new WorkspaceDtos.DecisionView(decision.getPublicId(),
                decision.getDecision().name(), decision.getReason(),
                actor == null ? null : actor.fullName(), decision.getCreatedAt());
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
