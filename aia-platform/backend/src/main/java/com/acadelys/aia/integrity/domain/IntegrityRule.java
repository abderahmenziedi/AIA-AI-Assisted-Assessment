package com.acadelys.aia.integrity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Per-organization configurable integrity detection rule. One row per
 * (org, rule type); thresholds are tunable so recruiters adjust sensitivity
 * without code changes.
 */
@Entity
@Table(name = "integrity_rules")
public class IntegrityRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, length = 26, unique = true)
    private String publicId;

    @Column(name = "org_id", nullable = false)
    private Long orgId;

    /** Rule identifier, see {@link RuleType} constants. */
    @Column(name = "rule_type", nullable = false, length = 40)
    private String ruleType;

    @Column(nullable = false)
    private boolean enabled = true;

    /** Numeric threshold — meaning depends on the rule type. */
    @Column(name = "threshold_value", nullable = false)
    private int thresholdValue;

    /** Severity raised when the rule triggers: LOW / MEDIUM / HIGH. */
    @Column(nullable = false, length = 20)
    private String severity;

    @Column(nullable = false, length = 500)
    private String description;

    @JoinColumn(name = "org_id", insertable = false, updatable = false,
            foreignKey = @jakarta.persistence.ForeignKey(name = "fk_integrity_rules_org"))
    @ManyToOne(fetch = FetchType.LAZY)
    private com.acadelys.aia.organization.domain.Organization organization;

    protected IntegrityRule() {
    }

    public IntegrityRule(String publicId, Long orgId, String ruleType, boolean enabled,
            int thresholdValue, String severity, String description) {
        this.publicId = publicId;
        this.orgId = orgId;
        this.ruleType = ruleType;
        this.enabled = enabled;
        this.thresholdValue = thresholdValue;
        this.severity = severity;
        this.description = description;
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public Long getOrgId() {
        return orgId;
    }

    public String getRuleType() {
        return ruleType;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getThresholdValue() {
        return thresholdValue;
    }

    public void setThresholdValue(int thresholdValue) {
        this.thresholdValue = thresholdValue;
    }

    public String getSeverity() {
        return severity;
    }

    public void setSeverity(String severity) {
        this.severity = severity;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    /** Canonical rule types; stored as strings for forward compatibility. */
    public static final class RuleType {
        public static final String TAB_SWITCH = "TAB_SWITCH";
        public static final String PASTE = "PASTE";
        public static final String COPY = "COPY";
        public static final String RAPID_ANSWER = "RAPID_ANSWER";
        public static final String BLUR = "WINDOW_BLUR";

        private RuleType() {
        }
    }

    /** Severity levels for generated alerts. */
    public static final class Severity {
        public static final String LOW = "LOW";
        public static final String MEDIUM = "MEDIUM";
        public static final String HIGH = "HIGH";

        private Severity() {
        }
    }
}
