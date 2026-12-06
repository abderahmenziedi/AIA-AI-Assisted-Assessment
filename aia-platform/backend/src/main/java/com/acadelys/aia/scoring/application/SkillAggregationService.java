package com.acadelys.aia.scoring.application;

import com.acadelys.aia.question.domain.QuestionSkill;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.ResolvedSkillWeightDoc;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.SkillWeightDoc;
import com.acadelys.aia.scoring.application.rules.QuestionEvaluation;
import com.acadelys.aia.scoring.application.rules.ScoreMath;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Deterministic skill aggregation and weighted total (§15–§17).
 *
 * <p>Within a skill, each question contributes with the explicit weight
 * {@code question points × question-skill weight} (the per-version skill
 * weights sum to 1 by the question bank's validation). Across skills the
 * job's configured skill weights apply; when none are configured every
 * evidence skill weighs equally — an explicit, documented rule, never a
 * silent alteration of recruiter configuration.</p>
 *
 * <p>Questions pending manual review contribute to NOTHING: their weight
 * is excluded from the evaluated denominators, so partial totals are
 * honest about what they cover ({@code evaluatedPercent}).</p>
 */
@Service
public class SkillAggregationService {

    /** One question's evaluation joined with its skill links. */
    public record QuestionContribution(QuestionEvaluation evaluation,
            List<QuestionSkill> skills) {

        public QuestionContribution {
            skills = List.copyOf(skills);
        }
    }

    /** Aggregated outcome of one skill. */
    public record SkillAggregate(Long skillId, String slug, String name, BigDecimal percent,
            BigDecimal weight, BigDecimal weightedPoints, BigDecimal evaluatedPercent,
            int questionCount) {
    }

    /** The complete aggregation of one calculation. */
    public record Aggregation(List<SkillAggregate> skills,
            List<ResolvedSkillWeightDoc> resolvedWeights, BigDecimal totalPercent,
            BigDecimal totalRaw, BigDecimal totalMax, BigDecimal evaluatedPercent,
            boolean complete) {

        public Aggregation {
            skills = List.copyOf(skills);
            resolvedWeights = List.copyOf(resolvedWeights);
        }
    }

    /** Skill-level accumulators while scanning question contributions. */
    private static final class SkillAccumulator {

        private BigDecimal weightedPercentSum = BigDecimal.ZERO;
        private BigDecimal evaluatedWeight = BigDecimal.ZERO;
        private BigDecimal totalWeight = BigDecimal.ZERO;
        private int questionCount;
    }

    /**
     * Aggregates question evaluations into skill scores and the weighted
     * total. Pure: only the arguments influence the outcome, and skills are
     * processed in slug order so the result is stable independent of map
     * iteration order.
     */
    public Aggregation aggregate(List<QuestionContribution> contributions,
            Map<Long, Skill> skillsById, List<SkillWeightDoc> configuredWeights,
            Map<String, Long> skillIdsByPublicId) {

        Map<Long, SkillAccumulator> accumulators = new LinkedHashMap<>();
        BigDecimal totalRaw = BigDecimal.ZERO;
        BigDecimal totalMax = BigDecimal.ZERO;
        BigDecimal evaluatedMax = BigDecimal.ZERO;
        boolean complete = true;

        for (QuestionContribution contribution : contributions) {
            QuestionEvaluation evaluation = contribution.evaluation();
            boolean evaluated =
                    evaluation.status() != QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED;
            totalMax = totalMax.add(evaluation.maxScore());
            if (evaluated) {
                totalRaw = totalRaw.add(evaluation.rawScore());
                evaluatedMax = evaluatedMax.add(evaluation.maxScore());
            } else {
                complete = false;
            }

            for (QuestionSkill link : contribution.skills()) {
                SkillAccumulator accumulator = accumulators
                        .computeIfAbsent(link.getSkillId(), unused -> new SkillAccumulator());
                BigDecimal contributionWeight = evaluation.maxScore()
                        .multiply(link.getWeight());
                accumulator.totalWeight = accumulator.totalWeight.add(contributionWeight);
                accumulator.questionCount++;
                if (evaluated) {
                    accumulator.weightedPercentSum = accumulator.weightedPercentSum
                            .add(evaluation.percent().multiply(contributionWeight));
                    accumulator.evaluatedWeight =
                            accumulator.evaluatedWeight.add(contributionWeight);
                }
            }
        }

        // Resolve the cross-skill weights: configured values are
        // authoritative; with no configuration every evidence skill weighs 1.
        Map<Long, BigDecimal> configured = new LinkedHashMap<>();
        boolean hasConfiguration = configuredWeights != null && !configuredWeights.isEmpty();
        if (hasConfiguration) {
            for (SkillWeightDoc doc : configuredWeights) {
                Long skillId = skillIdsByPublicId.get(doc.skillId());
                if (skillId != null && doc.weight() != null) {
                    configured.put(skillId, doc.weight());
                }
            }
        }

        List<SkillAggregate> aggregates = new ArrayList<>();
        List<ResolvedSkillWeightDoc> resolved = new ArrayList<>();
        BigDecimal weightedTotalSum = BigDecimal.ZERO;
        BigDecimal usedWeightSum = BigDecimal.ZERO;

        List<Long> orderedSkillIds = accumulators.keySet().stream()
                .sorted(Comparator.comparing(id -> {
                    Skill skill = skillsById.get(id);
                    return skill == null ? String.valueOf(id) : skill.getSlug();
                }))
                .toList();

        for (Long skillId : orderedSkillIds) {
            SkillAccumulator accumulator = accumulators.get(skillId);
            Skill skill = skillsById.get(skillId);
            String slug = skill == null ? "unknown" : skill.getSlug();
            String name = skill == null ? "Unknown skill" : skill.getName();

            BigDecimal percent = accumulator.evaluatedWeight.signum() > 0
                    ? ScoreMath.fraction(accumulator.weightedPercentSum,
                            accumulator.evaluatedWeight)
                            .setScale(ScoreMath.SCALE, RoundingMode.HALF_UP)
                    : null;
            BigDecimal skillEvaluated = accumulator.totalWeight.signum() > 0
                    ? ScoreMath.percentOf(ScoreMath.fraction(accumulator.evaluatedWeight,
                            accumulator.totalWeight))
                    : null;

            BigDecimal weight = hasConfiguration
                    ? configured.getOrDefault(skillId, BigDecimal.ZERO)
                    : BigDecimal.ONE;
            resolved.add(new ResolvedSkillWeightDoc(
                    skill == null ? null : skill.getPublicId(), slug, name,
                    weight, hasConfiguration && configured.containsKey(skillId)));

            BigDecimal weightedPoints = null;
            if (percent != null && weight.signum() > 0) {
                weightedPoints = percent.multiply(weight)
                        .setScale(4, RoundingMode.HALF_UP);
                weightedTotalSum = weightedTotalSum.add(percent.multiply(weight));
                usedWeightSum = usedWeightSum.add(weight);
            }

            aggregates.add(new SkillAggregate(skillId, slug, name, percent, weight,
                    weightedPoints, skillEvaluated, accumulator.questionCount));
        }

        BigDecimal totalPercent = usedWeightSum.signum() > 0
                ? ScoreMath.fraction(weightedTotalSum, usedWeightSum)
                        .setScale(ScoreMath.SCALE, RoundingMode.HALF_UP)
                : null;
        BigDecimal evaluatedPercent = totalMax.signum() > 0
                ? ScoreMath.percentOf(ScoreMath.fraction(evaluatedMax, totalMax))
                : null;

        return new Aggregation(aggregates, resolved, totalPercent,
                ScoreMath.scaled(totalRaw), ScoreMath.scaled(totalMax), evaluatedPercent,
                complete);
    }
}
