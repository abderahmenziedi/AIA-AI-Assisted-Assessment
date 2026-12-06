package com.acadelys.aia.integrity.application;

/**
 * Canonical integrity rule types, default thresholds/severities and rule
 * descriptions. Shared by seeding, evaluation and API serialization.
 */
public final class IntegrityDefaults {

    /** Default threshold for TAB_SWITCH (open alert after N switches). */
    public static final int TAB_SWITCH_THRESHOLD = 5;
    /** Default threshold for PASTE events. */
    public static final int PASTE_THRESHOLD = 3;
    /** Default threshold for COPY events. */
    public static final int COPY_THRESHOLD = 5;
    /** Default threshold for RAPID_ANSWER (seconds under which a submit is suspicious). */
    public static final int RAPID_ANSWER_THRESHOLD = 30;

    private IntegrityDefaults() {
    }

    /** A default rule definition (type, threshold, severity, description). */
    public record DefaultRule(String type, int threshold, String severity, String description) {
    }

    public static java.util.List<DefaultRule> defaults() {
        return java.util.List.of(
                new DefaultRule(com.acadelys.aia.integrity.domain.IntegrityRule.RuleType.TAB_SWITCH,
                        TAB_SWITCH_THRESHOLD,
                        com.acadelys.aia.integrity.domain.IntegrityRule.Severity.MEDIUM,
                        "Candidate left the assessment window multiple times."),
                new DefaultRule(com.acadelys.aia.integrity.domain.IntegrityRule.RuleType.PASTE,
                        PASTE_THRESHOLD,
                        com.acadelys.aia.integrity.domain.IntegrityRule.Severity.MEDIUM,
                        "Unusual amount of pasted content in answers."),
                new DefaultRule(com.acadelys.aia.integrity.domain.IntegrityRule.RuleType.COPY,
                        COPY_THRESHOLD,
                        com.acadelys.aia.integrity.domain.IntegrityRule.Severity.LOW,
                        "Unusual amount of copied content during the session."),
                new DefaultRule(com.acadelys.aia.integrity.domain.IntegrityRule.RuleType.RAPID_ANSWER,
                        RAPID_ANSWER_THRESHOLD,
                        com.acadelys.aia.integrity.domain.IntegrityRule.Severity.HIGH,
                        "Answers submitted suspiciously fast, unlikely to reflect real work."));
    }
}
