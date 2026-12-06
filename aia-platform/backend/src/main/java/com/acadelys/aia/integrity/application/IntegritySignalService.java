package com.acadelys.aia.integrity.application;

import com.acadelys.aia.integrity.domain.IntegrityAlert;
import com.acadelys.aia.integrity.domain.IntegrityEvent;
import com.acadelys.aia.integrity.domain.IntegrityRule;
import com.acadelys.aia.integrity.infrastructure.IntegrityAlertRepository;
import com.acadelys.aia.integrity.infrastructure.IntegrityEventRepository;
import com.acadelys.aia.integrity.infrastructure.IntegrityRuleRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ingests behavior signals from the candidate runtime and evaluates them
 * against the organization's rules. Signals are persisted, then rules fire
 * OPEN alerts (aggregating repeat signals into the same alert until it is
 * resolved). Alerts are decision-support evidence only — they never alter
 * deterministic scores.
 */
@Service
public class IntegritySignalService {

    private static final Logger log = LoggerFactory.getLogger(IntegritySignalService.class);

    private final IntegrityEventRepository eventRepository;
    private final IntegrityAlertRepository alertRepository;
    private final IntegrityRuleRepository ruleRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /** Rolling-window definitions per rule type (minutes). */
    private static final Map<String, Integer> WINDOW_MINUTES = Map.of(
            IntegrityRule.RuleType.TAB_SWITCH, 10,
            IntegrityRule.RuleType.PASTE, 10,
            IntegrityRule.RuleType.COPY, 10,
            IntegrityRule.RuleType.RAPID_ANSWER, 60);

    public IntegritySignalService(IntegrityEventRepository eventRepository,
            IntegrityAlertRepository alertRepository, IntegrityRuleRepository ruleRepository,
            ObjectMapper objectMapper, Clock clock) {
        this.eventRepository = eventRepository;
        this.alertRepository = alertRepository;
        this.ruleRepository = ruleRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Ingest one signal and run rule evaluation. Idempotent and safe for
     * concurrent submissions: alert aggregation uses a per-session/type lock.
     */
    @Transactional
    public void ingest(Long orgId, Long sessionId, String eventType, JsonNode details) {
        Instant now = clock.instant();
        String sanitized = sanitize(details);
        eventRepository.save(new IntegrityEvent(orgId, sessionId, eventType, sanitized, now, now));
        evaluate(orgId, sessionId, eventType, sanitized, now);
    }

    private void evaluate(Long orgId, Long sessionId, String eventType, String details,
            Instant now) {
        IntegrityRule rule = ruleRepository.findByOrgIdAndRuleType(orgId, eventType).orElse(null);
        if (rule == null || !rule.isEnabled()) {
            return;
        }
        int windowMinutes = WINDOW_MINUTES.getOrDefault(eventType, 10);
        Instant windowStart = now.minus(windowMinutes, ChronoUnit.MINUTES);
        long hits = eventRepository.countBySessionIdAndEventTypeAndOccurredAtAfter(
                sessionId, eventType, windowStart);
        if (hits < rule.getThresholdValue()) {
            return;
        }
        synchronized (alertLock(sessionId, eventType)) {
            var existing = alertRepository
                    .findFirstBySessionIdAndRuleTypeAndStatusOrderByCreatedAtDesc(
                            sessionId, eventType, IntegrityAlert.STATUS_OPEN);
            if (existing.isPresent()) {
                IntegrityAlert alert = existing.get();
                alert.incrementCount();
                alertRepository.save(alert);
            } else {
                alertRepository.save(new IntegrityAlert(
                        UlidCreator.getUlid().toString(), orgId, sessionId,
                        eventType, rule.getSeverity(), (int) hits, details, now));
            }
        }
        log.debug("integrity rule {} evaluated for session {} ({} hits in window)",
                eventType, sessionId, hits);
    }

    /** Allowed metadata keys — everything else (answer content, free text…) is dropped. */
    private static final java.util.Set<String> ALLOWED_KEYS = java.util.Set.of(
            "stepOrder", "elapsedSec", "questionType");

    /** Keep only allow-listed small scalar metadata; never answer content. */
    private String sanitize(JsonNode details) {
        if (details == null || details.isNull()) {
            return null;
        }
        try {
            var clean = objectMapper.createObjectNode();
            if (details.isObject()) {
                details.fields().forEachRemaining(e -> {
                    JsonNode v = e.getValue();
                    if (ALLOWED_KEYS.contains(e.getKey()) && v.isValueNode()
                            && v.asText().length() <= 50) {
                        clean.set(e.getKey(), v);
                    }
                });
            }
            return objectMapper.writeValueAsString(clean);
        } catch (Exception ex) {
            log.warn("integrity signal sanitization failed; storing null details", ex);
            return null;
        }
    }

    private static final Map<String, Object> LOCKS = new ConcurrentHashMap<>();

    private static Object alertLock(Long sessionId, String eventType) {
        return LOCKS.computeIfAbsent(sessionId + ":" + eventType, k -> new Object());
    }
}
