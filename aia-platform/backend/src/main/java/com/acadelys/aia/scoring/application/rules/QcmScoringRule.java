package com.acadelys.aia.scoring.application.rules;

import com.acadelys.aia.question.application.QuestionJsonCodec;
import com.acadelys.aia.question.domain.ChoiceMode;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.ScoringMethod;
import com.acadelys.aia.session.application.SessionJsonCodec;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Deterministic QCM scoring against the pinned version's answer key (§9).
 *
 * <p>Explicit rules — no hidden heuristics:</p>
 * <ul>
 *   <li>SINGLE choice: full credit when the selection equals the key,
 *       zero otherwise.</li>
 *   <li>MULTIPLE choice (documented partial-credit rule):
 *       {@code max(0, correctSelected − incorrectSelected) / totalCorrect}.
 *       Selecting everything therefore never pays.</li>
 *   <li>No saved selection: UNANSWERED, zero.</li>
 * </ul>
 */
@Component
public class QcmScoringRule implements QuestionScoringRule {

    private final QuestionJsonCodec questionJson;
    private final SessionJsonCodec sessionJson;

    public QcmScoringRule(QuestionJsonCodec questionJson, SessionJsonCodec sessionJson) {
        this.questionJson = questionJson;
        this.sessionJson = sessionJson;
    }

    @Override
    public boolean supports(QuestionType type) {
        return type == QuestionType.QCM;
    }

    @Override
    public QuestionEvaluation evaluate(EvaluationInput input) {
        Set<String> selected = selectedOptionIds(input);
        if (selected.isEmpty()) {
            return RuleSupport.unanswered(input.maxPoints());
        }

        QuestionJsonCodec.QcmAnswerKeyDoc key =
                questionJson.readQcmAnswerKey(input.version().getAnswerKeyJson());
        QuestionJsonCodec.QcmOptionsDoc options =
                questionJson.readQcmOptions(input.version().getOptionsJson());
        Set<String> correct = new LinkedHashSet<>(key.correctOptionIds());
        if (correct.isEmpty()) {
            // A published QCM always has a key; a missing one is a data
            // problem — refuse to fabricate a score.
            return new QuestionEvaluation(QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED,
                    ScoringMethod.NONE, null,
                    new BigDecimal(input.maxPoints()).setScale(ScoreMath.SCALE), null,
                    Map.of("reason", "MISSING_ANSWER_KEY"), List.of());
        }

        long correctSelected = selected.stream().filter(correct::contains).count();
        long incorrectSelected = selected.size() - correctSelected;

        BigDecimal fractionValue;
        if (options.mode() == ChoiceMode.SINGLE) {
            fractionValue = selected.equals(correct) ? BigDecimal.ONE : BigDecimal.ZERO;
        } else {
            long numerator = Math.max(0, correctSelected - incorrectSelected);
            fractionValue = ScoreMath.fraction(BigDecimal.valueOf(numerator),
                    BigDecimal.valueOf(correct.size()));
        }

        BigDecimal max = new BigDecimal(input.maxPoints())
                .setScale(ScoreMath.SCALE, RoundingMode.HALF_UP);
        Map<String, Object> detail = new HashMap<>();
        detail.put("mode", options.mode().name());
        detail.put("selectedOptionIds", new ArrayList<>(selected));
        detail.put("correctOptionIds", new ArrayList<>(correct));
        detail.put("correctSelected", correctSelected);
        detail.put("incorrectSelected", incorrectSelected);
        detail.put("totalCorrect", correct.size());

        String summary = options.mode() == ChoiceMode.SINGLE
                ? (fractionValue.signum() > 0 ? "Correct answer" : "Incorrect answer")
                : correctSelected + "/" + correct.size() + " correct options selected"
                        + (incorrectSelected > 0 ? ", " + incorrectSelected + " incorrect" : "");

        return new QuestionEvaluation(QuestionEvaluationStatus.SCORED, ScoringMethod.QCM_AUTO,
                ScoreMath.pointsOf(fractionValue, max), max, ScoreMath.percentOf(fractionValue),
                detail,
                List.of(QuestionEvaluation.EvidenceRef.answer(input.answer().getId(), summary)));
    }

    private Set<String> selectedOptionIds(EvaluationInput input) {
        if (input.answer() == null) {
            return Set.of();
        }
        JsonNode payload = sessionJson.readPayload(input.answer().getPayloadJson());
        if (payload == null || !payload.path("selectedOptionIds").isArray()) {
            return Set.of();
        }
        Set<String> selected = new LinkedHashSet<>();
        payload.get("selectedOptionIds").forEach(node -> selected.add(node.asText()));
        return selected;
    }
}
