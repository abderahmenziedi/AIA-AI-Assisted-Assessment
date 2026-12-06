package com.acadelys.aia.scoring.application.rules;

import com.acadelys.aia.scoring.domain.ManualEvaluation;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.ScoringMethod;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

/** Outcomes shared by several rules (explicit, documented, deterministic). */
final class RuleSupport {

    private RuleSupport() {
    }

    /**
     * The unanswered rule (§9/§27): no saved answer scores ZERO — a real,
     * deterministic evaluation, distinct from "not scored yet".
     */
    static QuestionEvaluation unanswered(int maxPoints) {
        BigDecimal max = new BigDecimal(maxPoints).setScale(ScoreMath.SCALE, RoundingMode.HALF_UP);
        return new QuestionEvaluation(QuestionEvaluationStatus.UNANSWERED, ScoringMethod.NONE,
                BigDecimal.ZERO.setScale(ScoreMath.SCALE), max,
                BigDecimal.ZERO.setScale(ScoreMath.SCALE),
                Map.of("reason", "NO_ANSWER"), List.of());
    }

    /**
     * Consumes a reviewer's rubric evaluation as evidence: the question
     * scores the evaluation's percent applied to its own point value. The
     * manual record itself stays untouched (§25).
     */
    static QuestionEvaluation fromManualEvaluation(ManualEvaluation manual, Long answerId,
            int maxPoints) {
        BigDecimal max = new BigDecimal(maxPoints).setScale(ScoreMath.SCALE, RoundingMode.HALF_UP);
        BigDecimal fraction = ScoreMath.fraction(manual.getPercent(), ScoreMath.HUNDRED);
        BigDecimal raw = ScoreMath.pointsOf(fraction, max);
        List<QuestionEvaluation.EvidenceRef> evidence = answerId == null
                ? List.of(manualRef(manual))
                : List.of(manualRef(manual), QuestionEvaluation.EvidenceRef.answer(answerId,
                        "Candidate answer snapshot"));
        return new QuestionEvaluation(QuestionEvaluationStatus.SCORED, ScoringMethod.RUBRIC_MANUAL,
                raw, max, ScoreMath.scaled(manual.getPercent()),
                Map.of("evaluation", "MANUAL_RUBRIC",
                        "rubricRawScore", manual.getRawScore().toPlainString(),
                        "rubricMaxScore", manual.getMaxScore().toPlainString()),
                evidence);
    }

    private static QuestionEvaluation.EvidenceRef manualRef(ManualEvaluation manual) {
        return QuestionEvaluation.EvidenceRef.manual(manual.getId(),
                "Rubric evaluation — " + manual.getRawScore().stripTrailingZeros().toPlainString()
                        + "/" + manual.getMaxScore().stripTrailingZeros().toPlainString()
                        + " points");
    }
}
