package com.acadelys.aia.integrity.application;

import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.integrity.api.IntegrityDtos;
import com.acadelys.aia.integrity.domain.IntegrityAlert;
import com.acadelys.aia.integrity.infrastructure.IntegrityAlertRepository;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.infrastructure.AssessmentSessionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

/**
 * Recruiter-facing integrity queries and review workflow: per-session
 * summaries, alert resolution (DISMISSED / CONFIRMED) and per-organization
 * alert feeds. Everything is tenant-scoped; cross-tenant ids resolve to 404
 * without existence hints.
 */
@Service
public class IntegrityReviewService {

    private final IntegrityAlertRepository alertRepository;
    private final AssessmentSessionRepository sessionRepository;
    private final ApplicationRepository applicationRepository;
    private final Clock clock;

    public IntegrityReviewService(IntegrityAlertRepository alertRepository,
            AssessmentSessionRepository sessionRepository,
            ApplicationRepository applicationRepository, Clock clock) {
        this.alertRepository = alertRepository;
        this.sessionRepository = sessionRepository;
        this.applicationRepository = applicationRepository;
        this.clock = clock;
    }

    /** Integrity summary for one application's session (recruiter view). */
    @Transactional(readOnly = true)
    public IntegrityDtos.SessionIntegrityView sessionIntegrity(Long orgId, String applicationPublicId) {
        Application application = applicationRepository
                .findByPublicIdAndOrgId(applicationPublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND",
                        "No such application in this organization."));
        AssessmentSession session = sessionRepository
                .findByApplicationId(application.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "NO_SESSION",
                        "No assessment session exists for this application yet."));
        List<IntegrityAlert> alerts = alertRepository
                .findBySessionIdOrderByCreatedAtDesc(session.getId());
        long open = alerts.stream().filter(a -> IntegrityAlert.STATUS_OPEN.equals(a.getStatus())).count();
        long dismissed = alerts.stream()
                .filter(a -> IntegrityAlert.STATUS_DISMISSED.equals(a.getStatus())).count();
        long confirmed = alerts.stream()
                .filter(a -> IntegrityAlert.STATUS_CONFIRMED.equals(a.getStatus())).count();
        List<IntegrityDtos.AlertView> views = alerts.stream().map(this::toView).toList();
        return new IntegrityDtos.SessionIntegrityView(session.getPublicId(), open, dismissed,
                confirmed, riskLevel(open, confirmed), views);
    }

    /** Resolve one alert. Only OPEN alerts can be resolved. */
    @Transactional
    public IntegrityDtos.AlertView resolve(Long orgId, String alertPublicId, String decision,
            Long reviewerId, String notes) {
        if (!IntegrityAlert.STATUS_DISMISSED.equals(decision)
                && !IntegrityAlert.STATUS_CONFIRMED.equals(decision)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DECISION",
                    "Decision must be DISMISSED or CONFIRMED.");
        }
        IntegrityAlert alert = alertRepository.findByPublicIdAndOrgId(alertPublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND",
                        "No such alert in this organization."));
        if (!IntegrityAlert.STATUS_OPEN.equals(alert.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_RESOLVED",
                    "This alert has already been resolved.");
        }
        alert.resolve(decision, reviewerId, notes, clock.instant());
        alertRepository.save(alert);
        return toView(alert);
    }

    /** Simple risk ladder: 0 = clean, 1 = some signals, 2 = confirmed fraud. */
    private int riskLevel(long open, long confirmed) {
        if (confirmed > 0) {
            return 2;
        }
        return open > 0 ? 1 : 0;
    }

    private IntegrityDtos.AlertView toView(IntegrityAlert a) {
        return new IntegrityDtos.AlertView(a.getPublicId(), null, a.getRuleType(),
                a.getSeverity(), a.getStatus(), a.getCount(), a.getCreatedAt(),
                a.getResolvedAt(), a.getResolutionNotes());
    }
}
