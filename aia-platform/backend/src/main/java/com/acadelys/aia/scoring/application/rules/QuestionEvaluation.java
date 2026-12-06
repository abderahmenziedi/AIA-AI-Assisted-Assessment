package com.acadelys.aia.scoring.application.rules;

import com.acadelys.aia.scoring.domain.EvidenceType;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.ScoringMethod;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Deterministic outcome of one rule for one question. {@code rawScore} and
 * {@code percent} are null exactly when the status is
 * {@code MANUAL_REVIEW_REQUIRED} — a pending question has no number, never
 * a fake zero. {@code detail} is the rule's explanation of HOW the number
 * was obtained; {@code evidence} links the concrete records behind it.
 */
public record QuestionEvaluation(
        QuestionEvaluationStatus status,
        ScoringMethod method,
        BigDecimal rawScore,
        BigDecimal maxScore,
        BigDecimal percent,
        Map<String, Object> detail,
        List<EvidenceRef> evidence) {

    public QuestionEvaluation {
        detail = detail == null ? Map.of() : Map.copyOf(detail);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }

    /** One link to a concrete evidence record. */
    public record EvidenceRef(EvidenceType type, Long answerId, Long codeRunId,
            Long manualEvaluationId, String summary) {

        public static EvidenceRef answer(Long answerId, String summary) {
            return new EvidenceRef(EvidenceType.ANSWER, answerId, null, null, summary);
        }

        public static EvidenceRef codeRun(Long codeRunId, String summary) {
            return new EvidenceRef(EvidenceType.CODE_RUN, null, codeRunId, null, summary);
        }

        public static EvidenceRef manual(Long manualEvaluationId, String summary) {
            return new EvidenceRef(EvidenceType.MANUAL_EVALUATION, null, null,
                    manualEvaluationId, summary);
        }
    }
}
