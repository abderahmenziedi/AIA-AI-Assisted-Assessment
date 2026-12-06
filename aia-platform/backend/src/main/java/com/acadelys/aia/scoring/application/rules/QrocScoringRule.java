package com.acadelys.aia.scoring.application.rules;

import com.acadelys.aia.question.application.QuestionJsonCodec;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.ScoringMethod;
import com.acadelys.aia.session.application.SessionJsonCodec;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Deterministic QROC evaluation (§10) — NO AI, no similarity heuristics.
 *
 * <p>The candidate text is normalized (trim, collapse whitespace runs,
 * lowercase unless the key is case-sensitive) and compared against the
 * version's expected answer and accepted alternatives. A match earns full
 * credit; anything else is routed to MANUAL review — a non-match on free
 * text does not deterministically mean "wrong", so the engine refuses to
 * fabricate a zero. A reviewer resolves it through the rubric evaluation,
 * which this rule then consumes.</p>
 */
@Component
public class QrocScoringRule implements QuestionScoringRule {

    private final QuestionJsonCodec questionJson;
    private final SessionJsonCodec sessionJson;

    public QrocScoringRule(QuestionJsonCodec questionJson, SessionJsonCodec sessionJson) {
        this.questionJson = questionJson;
        this.sessionJson = sessionJson;
    }

    @Override
    public boolean supports(QuestionType type) {
        return type == QuestionType.QROC;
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

        QuestionJsonCodec.QrocAnswerKeyDoc key =
                questionJson.readQrocAnswerKey(input.version().getAnswerKeyJson());
        List<String> candidates = new ArrayList<>();
        if (key.expectedAnswer() != null && !key.expectedAnswer().isBlank()) {
            candidates.add(key.expectedAnswer());
        }
        candidates.addAll(key.acceptedAnswers());

        String normalized = normalize(text, key.caseSensitive());
        String matched = candidates.stream()
                .filter(candidate -> normalize(candidate, key.caseSensitive()).equals(normalized))
                .findFirst().orElse(null);

        BigDecimal max = new BigDecimal(input.maxPoints())
                .setScale(ScoreMath.SCALE, RoundingMode.HALF_UP);
        if (matched != null) {
            return new QuestionEvaluation(QuestionEvaluationStatus.SCORED,
                    ScoringMethod.QROC_AUTO, max, max, ScoreMath.percentOf(BigDecimal.ONE),
                    Map.of("matched", true, "caseSensitive", key.caseSensitive()),
                    List.of(QuestionEvaluation.EvidenceRef.answer(input.answer().getId(),
                            "Matched an accepted answer")));
        }
        return new QuestionEvaluation(QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED,
                ScoringMethod.NONE, null, max, null,
                Map.of("matched", false, "caseSensitive", key.caseSensitive()),
                List.of(QuestionEvaluation.EvidenceRef.answer(input.answer().getId(),
                        "No deterministic match — awaiting review")));
    }

    /** trim + collapse whitespace runs (+ lowercase unless case-sensitive). */
    static String normalize(String value, boolean caseSensitive) {
        String collapsed = value.trim().replaceAll("\\s+", " ");
        return caseSensitive ? collapsed : collapsed.toLowerCase(Locale.ROOT);
    }

    private String answerText(EvaluationInput input) {
        if (input.answer() == null) {
            return null;
        }
        JsonNode payload = sessionJson.readPayload(input.answer().getPayloadJson());
        return payload == null ? null : payload.path("text").asText(null);
    }
}
