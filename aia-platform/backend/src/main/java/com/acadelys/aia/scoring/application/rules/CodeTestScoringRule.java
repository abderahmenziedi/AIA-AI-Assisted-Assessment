package com.acadelys.aia.scoring.application.rules;

import com.acadelys.aia.execution.api.ExecutionMessages.TestSummary;
import com.acadelys.aia.execution.domain.CodeRun;
import com.acadelys.aia.execution.domain.CodeRunStatus;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.ScoringMethod;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Deterministic CODE / DEBUG scoring from Prompt 08 execution evidence
 * (§11/§12): the pass ratio of the latest terminal code run —
 * {@code passed / total} over ALL tests (visible + hidden; the runner's
 * totals already include hidden aggregates). Never scored on style, length
 * or names.
 *
 * <p>Explicit edge rules:</p>
 * <ul>
 *   <li>Run terminal without test results (compile error, runtime crash
 *       before tests, limits exceeded): candidate-attributable — scores
 *       ZERO deterministically.</li>
 *   <li>Run ended in SYSTEM_ERROR / CANCELLED, or code saved but never
 *       run: no trustworthy execution evidence — MANUAL review, never a
 *       fabricated zero.</li>
 *   <li>No saved code: UNANSWERED, zero.</li>
 * </ul>
 */
@Component
public class CodeTestScoringRule implements QuestionScoringRule {

    private static final Logger log = LoggerFactory.getLogger(CodeTestScoringRule.class);

    private final ObjectMapper objectMapper;

    public CodeTestScoringRule(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(QuestionType type) {
        return type == QuestionType.CODE || type == QuestionType.DEBUG;
    }

    @Override
    public QuestionEvaluation evaluate(EvaluationInput input) {
        if (input.answer() == null) {
            return RuleSupport.unanswered(input.maxPoints());
        }
        if (input.manualEvaluation() != null) {
            return RuleSupport.fromManualEvaluation(input.manualEvaluation(),
                    input.answer().getId(), input.maxPoints());
        }

        CodeRun run = input.latestRun();
        BigDecimal max = new BigDecimal(input.maxPoints())
                .setScale(ScoreMath.SCALE, RoundingMode.HALF_UP);
        if (run == null || run.getStatus() == CodeRunStatus.SYSTEM_ERROR
                || run.getStatus() == CodeRunStatus.CANCELLED) {
            return new QuestionEvaluation(QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED,
                    ScoringMethod.NONE, null, max, null,
                    Map.of("reason", run == null ? "NO_EXECUTION" : "UNUSABLE_EXECUTION",
                            "runStatus", run == null ? "NONE" : run.getStatus().name()),
                    List.of(QuestionEvaluation.EvidenceRef.answer(input.answer().getId(),
                            "Code saved but no usable execution — awaiting review")));
        }

        TestSummary tests = readTests(run);
        Map<String, Object> detail = new HashMap<>();
        detail.put("runStatus", run.getStatus().name());
        detail.put("language", run.getLanguage());
        if (run.getExitClass() != null) {
            detail.put("exitClass", run.getExitClass());
        }

        BigDecimal fractionValue;
        String summary;
        if (tests != null && tests.total() > 0) {
            fractionValue = ScoreMath.fraction(BigDecimal.valueOf(tests.passed()),
                    BigDecimal.valueOf(tests.total()));
            detail.put("testsPassed", tests.passed());
            detail.put("testsTotal", tests.total());
            summary = tests.passed() + "/" + tests.total() + " tests passed";
        } else {
            // Terminal run that produced no test outcome (compile error,
            // crash, limit): a deterministic zero with the run as evidence.
            fractionValue = BigDecimal.ZERO;
            detail.put("testsPassed", 0);
            detail.put("testsTotal", tests == null ? 0 : tests.total());
            summary = "No tests passed (" + run.getStatus().name() + ")";
        }

        return new QuestionEvaluation(QuestionEvaluationStatus.SCORED, ScoringMethod.CODE_TESTS,
                ScoreMath.pointsOf(fractionValue, max), max, ScoreMath.percentOf(fractionValue),
                detail,
                List.of(QuestionEvaluation.EvidenceRef.codeRun(run.getId(), summary),
                        QuestionEvaluation.EvidenceRef.answer(input.answer().getId(),
                                "Executed source snapshot")));
    }

    private TestSummary readTests(CodeRun run) {
        if (run.getTestResultJson() == null) {
            return null;
        }
        try {
            return objectMapper.readValue(run.getTestResultJson(), TestSummary.class);
        } catch (JsonProcessingException exception) {
            log.warn("Unreadable test_result_json for run {}; scoring as no tests.",
                    run.getPublicId(), exception);
            return null;
        }
    }
}
