package com.acadelys.aia.integrity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.integrity.api.IntegrityDtos;
import com.acadelys.aia.integrity.application.IntegrityReviewService;
import com.acadelys.aia.integrity.domain.IntegrityAlert;
import com.acadelys.aia.integrity.infrastructure.IntegrityAlertRepository;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.infrastructure.AssessmentSessionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Review-workflow unit tests: session summary aggregates counts and risk
 * level, resolution validates decisions and open-only state, and tenant
 * scoping resolves unknown ids to 404.
 */
class IntegrityReviewServiceTest {

    private IntegrityAlertRepository alertRepository;
    private AssessmentSessionRepository sessionRepository;
    private ApplicationRepository applicationRepository;
    private IntegrityReviewService service;

    private static final Long ORG = 1L;
    private static final Instant NOW = Instant.parse("2026-09-08T10:00:00Z");

    @BeforeEach
    void setUp() {
        alertRepository = mock(IntegrityAlertRepository.class);
        sessionRepository = mock(AssessmentSessionRepository.class);
        applicationRepository = mock(ApplicationRepository.class);
        service = new IntegrityReviewService(alertRepository, sessionRepository,
                applicationRepository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private Application application(Long id) {
        Application app = mock(Application.class);
        when(app.getId()).thenReturn(id);
        return app;
    }

    private AssessmentSession session(Long id) {
        AssessmentSession session = mock(AssessmentSession.class);
        when(session.getId()).thenReturn(id);
        when(session.getPublicId()).thenReturn("SESS01");
        return session;
    }

    @Test
    void summaryAggregatesCountsAndRiskLevel() {
        Application app = application(100L);
        AssessmentSession sess = session(200L);
        when(applicationRepository.findByPublicIdAndOrgId("APP01", ORG))
                .thenReturn(Optional.of(app));
        when(sessionRepository.findByApplicationId(100L))
                .thenReturn(Optional.of(sess));

        IntegrityAlert open = new IntegrityAlert("A1", ORG, 200L, "TAB_SWITCH",
                "MEDIUM", 5, null, NOW.minusSeconds(120));
        IntegrityAlert confirmed = new IntegrityAlert("A2", ORG, 200L, "PASTE",
                "HIGH", 3, null, NOW.minusSeconds(60));
        confirmed.resolve(IntegrityAlert.STATUS_CONFIRMED, 9L, "clear fraud", NOW);
        IntegrityAlert dismissed = new IntegrityAlert("A3", ORG, 200L, "COPY",
                "LOW", 2, null, NOW.minusSeconds(30));
        dismissed.resolve(IntegrityAlert.STATUS_DISMISSED, 9L, null, NOW);

        when(alertRepository.findBySessionIdOrderByCreatedAtDesc(200L))
                .thenReturn(List.of(open, confirmed, dismissed));

        IntegrityDtos.SessionIntegrityView view = service.sessionIntegrity(ORG, "APP01");

        assertThat(view.openAlerts()).isEqualTo(1);
        assertThat(view.confirmedAlerts()).isEqualTo(1);
        assertThat(view.dismissedAlerts()).isEqualTo(1);
        assertThat(view.riskLevel()).isEqualTo(2);
        assertThat(view.alerts()).hasSize(3);
        assertThat(view.sessionId()).isEqualTo("SESS01");
    }

    @Test
    void cleanSessionHasRiskLevelZero() {
        Application app = application(100L);
        AssessmentSession sess = session(200L);
        when(applicationRepository.findByPublicIdAndOrgId("APP01", ORG))
                .thenReturn(Optional.of(app));
        when(sessionRepository.findByApplicationId(100L))
                .thenReturn(Optional.of(sess));
        when(alertRepository.findBySessionIdOrderByCreatedAtDesc(200L))
                .thenReturn(List.of());

        IntegrityDtos.SessionIntegrityView view = service.sessionIntegrity(ORG, "APP01");

        assertThat(view.riskLevel()).isEqualTo(0);
        assertThat(view.openAlerts()).isZero();
    }

    @Test
    void unknownApplicationResolvesToNotFound() {
        when(applicationRepository.findByPublicIdAndOrgId("GHOST", ORG))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.sessionIntegrity(ORG, "GHOST"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void applicationWithoutSessionConflicts() {
        Application app = application(100L);
        when(applicationRepository.findByPublicIdAndOrgId("APP01", ORG))
                .thenReturn(Optional.of(app));
        when(sessionRepository.findByApplicationId(100L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.sessionIntegrity(ORG, "APP01"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void resolveValidatesDecision() {
        assertThatThrownBy(() -> service.resolve(ORG, "A1", "MAYBE", 9L, null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void resolveDismissesOpenAlert() {
        IntegrityAlert open = new IntegrityAlert("A1", ORG, 200L, "TAB_SWITCH",
                "MEDIUM", 5, null, NOW.minusSeconds(120));
        when(alertRepository.findByPublicIdAndOrgId("A1", ORG)).thenReturn(Optional.of(open));

        IntegrityDtos.AlertView view = service.resolve(ORG, "A1",
                IntegrityAlert.STATUS_DISMISSED, 9L, "benign");

        assertThat(view.status()).isEqualTo(IntegrityAlert.STATUS_DISMISSED);
        verify(alertRepository).save(open);
        assertThat(open.getResolvedBy()).isEqualTo(9L);
        assertThat(open.getResolvedAt()).isEqualTo(NOW);
    }

    @Test
    void cannotResolveAlreadyResolvedAlert() {
        IntegrityAlert confirmed = new IntegrityAlert("A1", ORG, 200L, "TAB_SWITCH",
                "MEDIUM", 5, null, NOW.minusSeconds(120));
        confirmed.resolve(IntegrityAlert.STATUS_CONFIRMED, 9L, null, NOW.minusSeconds(10));
        when(alertRepository.findByPublicIdAndOrgId("A1", ORG)).thenReturn(Optional.of(confirmed));

        assertThatThrownBy(() -> service.resolve(ORG, "A1",
                IntegrityAlert.STATUS_DISMISSED, 9L, null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void unknownAlertResolvesToNotFound() {
        when(alertRepository.findByPublicIdAndOrgId("GHOST", ORG)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolve(ORG, "GHOST",
                IntegrityAlert.STATUS_CONFIRMED, 9L, null))
                .isInstanceOf(ApiException.class);
    }
}
