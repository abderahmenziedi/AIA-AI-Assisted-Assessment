package com.acadelys.aia.scoring.application.rules;

import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.ScoringMethod;
import com.acadelys.aia.session.application.SessionJsonCodec;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * SYSTEM_DESIGN scoring (§13): primarily qualitative, so the engine NEVER
 * pretends to evaluate it automatically. An answered design question is
 * MANUAL_REVIEW_REQUIRED until a reviewer submits the structured rubric;
 * the rule then consumes that evaluation deterministically. An unanswered
 * one scores zero like every other question type.
 */
@Component
public class RubricScoringRule implements QuestionScoringRule {

    private final SessionJsonCodec sessionJson;

    public RubricScoringRule(SessionJsonCodec sessionJson) {
        this.sessionJson = sessionJson;
    }

    @Override
    public boolean supports(QuestionType type) {
        return type == QuestionType.SYSTEM_DESIGN;
    }

    @Override
    public QuestionEvaluation evaluate(EvaluationInput input) {
        String text = answerText(input);
        if (text == null || text.isBlank()) {
            return RuleSupport.unanswered(input.maxPoints());
        }
        if (input.manualEvaluation() != null) {
            return RuleSupport.fromManualEvaluation(input.manualEvaluation(),
                    input.answer().getId(), input.maxPoints());
        }
        BigDecimal max = new BigDecimal(input.maxPoints())
                .setScale(ScoreMath.SCALE, RoundingMode.HALF_UP);
        return new QuestionEvaluation(QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED,
                ScoringMethod.NONE, null, max, null,
                Map.of("reason", "RUBRIC_PENDING"),
                List.of(QuestionEvaluation.EvidenceRef.answer(input.answer().getId(),
                        "Awaiting rubric evaluation")));
    }

    private String answerText(EvaluationInput input) {
        if (input.answer() == null) {
            return null;
        }
        JsonNode payload = sessionJson.readPayload(input.answer().getPayloadJson());
        return payload == null ? null : payload.path("text").asText(null);
    }
}
