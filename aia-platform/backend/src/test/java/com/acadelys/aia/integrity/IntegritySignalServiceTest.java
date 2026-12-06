package com.acadelys.aia.integrity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acadelys.aia.integrity.application.IntegrityDefaults;
import com.acadelys.aia.integrity.application.IntegritySignalService;
import com.acadelys.aia.integrity.domain.IntegrityAlert;
import com.acadelys.aia.integrity.domain.IntegrityRule;
import com.acadelys.aia.integrity.infrastructure.IntegrityAlertRepository;
import com.acadelys.aia.integrity.infrastructure.IntegrityEventRepository;
import com.acadelys.aia.integrity.infrastructure.IntegrityRuleRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Rule-engine unit tests: signals below threshold never alert; reaching the
 * threshold opens one alert; repeat signals aggregate into the same open
 * alert instead of spawning duplicates; disabled rules are skipped; unknown
 * payload fields are stripped.
 */
class IntegritySignalServiceTest {

    private IntegrityEventRepository eventRepository;
    private IntegrityAlertRepository alertRepository;
    private IntegrityRuleRepository ruleRepository;
    private IntegritySignalService service;

    private static final Long ORG = 1L;
    private static final Long SESSION = 10L;
    private static final Instant NOW = Instant.parse("2026-09-08T10:00:00Z");

    @BeforeEach
    void setUp() {
        eventRepository = mock(IntegrityEventRepository.class);
        alertRepository = mock(IntegrityAlertRepository.class);
        ruleRepository = mock(IntegrityRuleRepository.class);
        ObjectMapper objectMapper = new ObjectMapper();
        service = new IntegritySignalService(eventRepository, alertRepository, ruleRepository,
                objectMapper, Clock.fixed(NOW, ZoneOffset.UTC));

        when(eventRepository.countBySessionIdAndEventTypeAndOccurredAtAfter(
                any(), any(), any())).thenReturn(0L);
    }

    private IntegrityRule rule(String type, boolean enabled, int threshold, String severity) {
        return new IntegrityRule("RULE01", ORG, type, enabled, threshold, severity, "desc");
    }

    @Test
    void belowThresholdNeverAlerts() {
        when(ruleRepository.findByOrgIdAndRuleType(ORG, IntegrityRule.RuleType.TAB_SWITCH))
                .thenReturn(Optional.of(rule(IntegrityRule.RuleType.TAB_SWITCH, true, 5,
                        IntegrityRule.Severity.MEDIUM)));
        when(eventRepository.countBySessionIdAndEventTypeAndOccurredAtAfter(
                eq(SESSION), eq(IntegrityRule.RuleType.TAB_SWITCH), any())).thenReturn(4L);

        service.ingest(ORG, SESSION, IntegrityRule.RuleType.TAB_SWITCH, null);

        verify(eventRepository).save(any());
        verify(alertRepository, never()).save(any());
    }

    @Test
    void reachingThresholdOpensAlert() {
        when(ruleRepository.findByOrgIdAndRuleType(ORG, IntegrityRule.RuleType.TAB_SWITCH))
                .thenReturn(Optional.of(rule(IntegrityRule.RuleType.TAB_SWITCH, true, 5,
                        IntegrityRule.Severity.MEDIUM)));
        when(eventRepository.countBySessionIdAndEventTypeAndOccurredAtAfter(
                eq(SESSION), eq(IntegrityRule.RuleType.TAB_SWITCH), any())).thenReturn(5L);
        when(alertRepository.findFirstBySessionIdAndRuleTypeAndStatusOrderByCreatedAtDesc(
                SESSION, IntegrityRule.RuleType.TAB_SWITCH, IntegrityAlert.STATUS_OPEN))
                .thenReturn(Optional.empty());

        service.ingest(ORG, SESSION, IntegrityRule.RuleType.TAB_SWITCH, null);

        ArgumentCaptor<IntegrityAlert> captor = ArgumentCaptor.forClass(IntegrityAlert.class);
        verify(alertRepository).save(captor.capture());
        IntegrityAlert alert = captor.getValue();
        assertThat(alert.getStatus()).isEqualTo(IntegrityAlert.STATUS_OPEN);
        assertThat(alert.getSeverity()).isEqualTo(IntegrityRule.Severity.MEDIUM);
        assertThat(alert.getCount()).isEqualTo(5);
        assertThat(alert.getOrgId()).isEqualTo(ORG);
        assertThat(alert.getSessionId()).isEqualTo(SESSION);
    }

    @Test
    void repeatSignalsAggregateIntoOpenAlert() {
        when(ruleRepository.findByOrgIdAndRuleType(ORG, IntegrityRule.RuleType.PASTE))
                .thenReturn(Optional.of(rule(IntegrityRule.RuleType.PASTE, true, 3,
                        IntegrityRule.Severity.MEDIUM)));
        when(eventRepository.countBySessionIdAndEventTypeAndOccurredAtAfter(
                eq(SESSION), eq(IntegrityRule.RuleType.PASTE), any())).thenReturn(4L);
        IntegrityAlert open = new IntegrityAlert("ALERT01", ORG, SESSION,
                IntegrityRule.RuleType.PASTE, IntegrityRule.Severity.MEDIUM, 3, null,
                NOW.minusSeconds(60));
        when(alertRepository.findFirstBySessionIdAndRuleTypeAndStatusOrderByCreatedAtDesc(
                SESSION, IntegrityRule.RuleType.PASTE, IntegrityAlert.STATUS_OPEN))
                .thenReturn(Optional.of(open));

        service.ingest(ORG, SESSION, IntegrityRule.RuleType.PASTE, null);

        ArgumentCaptor<IntegrityAlert> captor = ArgumentCaptor.forClass(IntegrityAlert.class);
        verify(alertRepository).save(captor.capture());
        assertThat(captor.getValue().getCount()).isEqualTo(4);
        assertThat(captor.getValue().getPublicId()).isEqualTo("ALERT01");
    }

    @Test
    void disabledRuleIsSkipped() {
        when(ruleRepository.findByOrgIdAndRuleType(ORG, IntegrityRule.RuleType.COPY))
                .thenReturn(Optional.of(rule(IntegrityRule.RuleType.COPY, false, 2,
                        IntegrityRule.Severity.LOW)));

        service.ingest(ORG, SESSION, IntegrityRule.RuleType.COPY, null);

        verify(eventRepository).save(any());
        verify(alertRepository, never()).save(any());
    }

    @Test
    void unknownRuleTypeIsStoredButNeverAlerts() {
        when(ruleRepository.findByOrgIdAndRuleType(ORG, "UNKNOWN_TYPE"))
                .thenReturn(Optional.empty());

        service.ingest(ORG, SESSION, "UNKNOWN_TYPE", null);

        verify(eventRepository).save(any());
        verify(alertRepository, never()).save(any());
    }

    @Test
    void payloadIsSanitized_unknownFieldsDropped() {
        when(ruleRepository.findByOrgIdAndRuleType(ORG, IntegrityRule.RuleType.RAPID_ANSWER))
                .thenReturn(Optional.of(rule(IntegrityRule.RuleType.RAPID_ANSWER, true, 30,
                        IntegrityRule.Severity.HIGH)));
        when(eventRepository.countBySessionIdAndEventTypeAndOccurredAtAfter(
                eq(SESSION), eq(IntegrityRule.RuleType.RAPID_ANSWER), any())).thenReturn(0L);

        ObjectMapper mapper = new ObjectMapper();
        var dirty = mapper.createObjectNode();
        dirty.put("elapsedSec", 12);
        dirty.put("evil", "x".repeat(500));
        dirty.put("answerText", "secret answer content");

        service.ingest(ORG, SESSION, IntegrityRule.RuleType.RAPID_ANSWER, dirty);

        ArgumentCaptor<com.acadelys.aia.integrity.domain.IntegrityEvent> captor =
                ArgumentCaptor.forClass(com.acadelys.aia.integrity.domain.IntegrityEvent.class);
        verify(eventRepository).save(captor.capture());
        String details = captor.getValue().getDetailsJson();
        assertThat(details).contains("elapsedSec");
        assertThat(details).doesNotContain("answerText");
        assertThat(details).doesNotContain("x".repeat(500));
    }

    @Test
    void defaultsCoverTheFourCoreRules() {
        var defaults = IntegrityDefaults.defaults();
        assertThat(defaults).hasSize(4);
        assertThat(defaults).extracting(IntegrityDefaults.DefaultRule::type)
                .containsExactlyInAnyOrder(
                        IntegrityRule.RuleType.TAB_SWITCH,
                        IntegrityRule.RuleType.PASTE,
                        IntegrityRule.RuleType.COPY,
                        IntegrityRule.RuleType.RAPID_ANSWER);
    }
}
