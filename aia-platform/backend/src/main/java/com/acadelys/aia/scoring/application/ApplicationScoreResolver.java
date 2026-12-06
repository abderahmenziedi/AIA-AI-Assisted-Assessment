package com.acadelys.aia.scoring.application;

import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.domain.SessionStatus;
import com.acadelys.aia.session.infrastructure.AssessmentSessionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The single tenant-isolation gate of every recruiter scoring operation
 * (§40): application public id → application IN THE CALLER'S ORGANIZATION
 * → its session. A cross-tenant id resolves to the same 404 as a missing
 * one — no existence hints.
 */
@Component
public class ApplicationScoreResolver {

    /** One application with its assessment session, tenant-proven. */
    public record ScoringTarget(Long orgId, Application application, AssessmentSession session) {
    }

    private final ApplicationRepository applicationRepository;
    private final AssessmentSessionRepository sessionRepository;
    private final CurrentContext currentContext;

    public ApplicationScoreResolver(ApplicationRepository applicationRepository,
            AssessmentSessionRepository sessionRepository, CurrentContext currentContext) {
        this.applicationRepository = applicationRepository;
        this.sessionRepository = sessionRepository;
        this.currentContext = currentContext;
    }

    /** Resolves the application and its session, or 404. */
    public ScoringTarget resolve(String applicationPublicId) {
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
        return new ScoringTarget(orgId, application, session);
    }

    /**
     * Same as {@link #resolve} but additionally requires the session to be
     * finished (§25): scoring runs over frozen evidence only — never
     * against a live session.
     */
    public ScoringTarget resolveScorable(String applicationPublicId) {
        ScoringTarget target = resolve(applicationPublicId);
        SessionStatus status = target.session().getStatus();
        if (status != SessionStatus.COMPLETED && status != SessionStatus.EXPIRED) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.SESSION_NOT_SCORABLE,
                    "The assessment is still in progress — evidence is not frozen yet.");
        }
        return target;
    }
}
