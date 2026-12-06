package com.acadelys.aia.scoring.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Serialization of the scoring module's JSON document columns. Same
 * defensive conventions as the question/session codecs: reading never
 * throws, so one corrupt row cannot break a report endpoint.
 *
 * <p>All numbers are {@link BigDecimal} — the engine's arithmetic must be
 * exactly reproducible (§17), and floating point is banned from anything
 * that can change a verdict.</p>
 */
@Component
public class ScoringJsonCodec {

    private static final Logger log = LoggerFactory.getLogger(ScoringJsonCodec.class);

    /** Built-in default verdict thresholds (percent), used when unconfigured. */
    public static final BigDecimal DEFAULT_HIRE_THRESHOLD = new BigDecimal("80.00");

    /** Built-in default MAYBE floor (percent). */
    public static final BigDecimal DEFAULT_MAYBE_THRESHOLD = new BigDecimal("60.00");

    /** Default maximum points of a question without an explicit points value. */
    public static final int DEFAULT_POINTS = 10;

    /**
     * config_json of scoring_configs — the recruiter-editable document.
     * Every field is optional; {@link #effectiveConfig} fills the defaults.
     */
    public record ScoringConfigDoc(List<SkillWeightDoc> skillWeights, ThresholdsDoc thresholds,
            Integer defaultPoints, RubricDoc rubric) {

        public ScoringConfigDoc {
            skillWeights = skillWeights == null ? null : List.copyOf(skillWeights);
        }
    }

    /** One configured skill weight — the skill is addressed by public ULID. */
    public record SkillWeightDoc(String skillId, BigDecimal weight) {
    }

    /** Verdict thresholds in percent: >= hire → HIRE, >= maybe → MAYBE. */
    public record ThresholdsDoc(BigDecimal hire, BigDecimal maybe) {
    }

    /** Versioned rubric used for manual review of SYSTEM_DESIGN questions. */
    public record RubricDoc(List<RubricCriterionDoc> criteria) {

        public RubricDoc {
            criteria = criteria == null ? List.of() : List.copyOf(criteria);
        }
    }

    /** One rubric criterion with its own scale and weight. */
    public record RubricCriterionDoc(String id, String label, String description, int maxScore,
            BigDecimal weight) {
    }

    /**
     * config_snapshot_json of score_results: the EFFECTIVE configuration a
     * calculation used, with skill references resolved to their snapshot
     * names — self-contained forever.
     */
    public record ConfigSnapshotDoc(int configVersion, List<ResolvedSkillWeightDoc> skillWeights,
            ThresholdsDoc thresholds, int defaultPoints, RubricDoc rubric) {

        public ConfigSnapshotDoc {
            skillWeights = skillWeights == null ? List.of() : List.copyOf(skillWeights);
        }
    }

    /** One resolved skill weight inside a config snapshot. */
    public record ResolvedSkillWeightDoc(String skillId, String slug, String name,
            BigDecimal weight, boolean configured) {
    }

    /**
     * penalties_json of score_results: explicit, attributed deductions in
     * percent points. Points are never silently subtracted (§20).
     */
    public record PenaltyDoc(String reason, BigDecimal points, String actorName, String at) {
    }

    /** rubric_json of manual_evaluations: one scored criterion per entry. */
    public record CriterionScoreDoc(String id, String label, int score, int maxScore,
            BigDecimal weight, String note) {
    }

    private final ObjectMapper objectMapper;

    public ScoringJsonCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** The built-in default rubric for SYSTEM_DESIGN manual review. */
    public static RubricDoc defaultRubric() {
        return new RubricDoc(List.of(
                new RubricCriterionDoc("architecture", "Architecture correctness",
                        "Sound components, responsibilities and data flow for the stated problem.",
                        5, new BigDecimal("0.30")),
                new RubricCriterionDoc("scalability", "Scalability",
                        "The design absorbs growth in traffic and data without redesign.",
                        5, new BigDecimal("0.25")),
                new RubricCriterionDoc("reliability", "Reliability",
                        "Failure modes are identified and mitigated (redundancy, recovery).",
                        5, new BigDecimal("0.25")),
                new RubricCriterionDoc("tradeoffs", "Trade-offs",
                        "Alternatives are weighed and choices are explicitly justified.",
                        5, new BigDecimal("0.20"))));
    }

    /** Fills every unset field of a stored config with the built-in default. */
    public static ScoringConfigDoc effectiveConfig(ScoringConfigDoc stored) {
        ScoringConfigDoc base = stored == null
                ? new ScoringConfigDoc(null, null, null, null) : stored;
        ThresholdsDoc thresholds = base.thresholds();
        if (thresholds == null || thresholds.hire() == null || thresholds.maybe() == null) {
            thresholds = new ThresholdsDoc(
                    thresholds == null || thresholds.hire() == null
                            ? DEFAULT_HIRE_THRESHOLD : thresholds.hire(),
                    thresholds == null || thresholds.maybe() == null
                            ? DEFAULT_MAYBE_THRESHOLD : thresholds.maybe());
        }
        RubricDoc rubric = base.rubric() == null || base.rubric().criteria().isEmpty()
                ? defaultRubric() : base.rubric();
        int points = base.defaultPoints() == null || base.defaultPoints() < 1
                ? DEFAULT_POINTS : base.defaultPoints().intValue();
        return new ScoringConfigDoc(base.skillWeights(), thresholds, points, rubric);
    }

    public String write(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unserializable scoring JSON document", exception);
        }
    }

    public ScoringConfigDoc readConfig(String json) {
        return read(json, new TypeReference<>() {
        }, new ScoringConfigDoc(null, null, null, null));
    }

    public ConfigSnapshotDoc readSnapshot(String json) {
        return read(json, new TypeReference<>() {
        }, new ConfigSnapshotDoc(0, List.of(),
                new ThresholdsDoc(DEFAULT_HIRE_THRESHOLD, DEFAULT_MAYBE_THRESHOLD),
                DEFAULT_POINTS, defaultRubric()));
    }

    public List<PenaltyDoc> readPenalties(String json) {
        return read(json, new TypeReference<>() {
        }, List.of());
    }

    public List<CriterionScoreDoc> readCriterionScores(String json) {
        return read(json, new TypeReference<>() {
        }, List.of());
    }

    /** Rule detail documents are free-form maps (rule-specific keys). */
    public Map<String, Object> readDetail(String json) {
        return read(json, new TypeReference<>() {
        }, Map.of());
    }

    private <T> T read(String json, TypeReference<T> type, T fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException exception) {
            log.warn("Unreadable scoring JSON document column; returning fallback.", exception);
            return fallback;
        }
    }
}
