package com.acadelys.aia.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.execution.domain.CodeRun;
import com.acadelys.aia.execution.domain.CodeRunStatus;
import com.acadelys.aia.question.application.QuestionJsonCodec;
import com.acadelys.aia.question.domain.AntiCheatLevel;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionSkill;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.scoring.application.ScoringJsonCodec;
import com.acadelys.aia.scoring.application.SkillAggregationService;
import com.acadelys.aia.scoring.application.SkillAggregationService.Aggregation;
import com.acadelys.aia.scoring.application.SkillAggregationService.QuestionContribution;
import com.acadelys.aia.scoring.application.VerdictService;
import com.acadelys.aia.scoring.application.rules.CodeTestScoringRule;
import com.acadelys.aia.scoring.application.rules.EvaluationInput;
import com.acadelys.aia.scoring.application.rules.QcmScoringRule;
import com.acadelys.aia.scoring.application.rules.QrocScoringRule;
import com.acadelys.aia.scoring.application.rules.QuestionEvaluation;
import com.acadelys.aia.scoring.application.rules.RubricScoringRule;
import com.acadelys.aia.scoring.domain.ManualEvaluation;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.ScoringMethod;
import com.acadelys.aia.scoring.domain.Verdict;
import com.acadelys.aia.session.application.SessionJsonCodec;
import com.acadelys.aia.session.domain.Answer;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Pure unit tests of the scoring rules, the skill aggregation and the
 * verdict thresholds (P9 §41). No Spring context: rules are exercised as
 * plain deterministic functions over immutable evidence, including the
 * mandatory determinism check (§42) — the same input evaluated repeatedly
 * must produce byte-identical numbers.
 */
class ScoringRulesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 8, 23, 12, 0);

    private final QuestionJsonCodec questionJson = new QuestionJsonCodec(JSON);
    private final SessionJsonCodec sessionJson = new SessionJsonCodec(JSON);
    private final QcmScoringRule qcmRule = new QcmScoringRule(questionJson, sessionJson);
    private final QrocScoringRule qrocRule = new QrocScoringRule(questionJson, sessionJson);
    private final CodeTestScoringRule codeRule = new CodeTestScoringRule(JSON);
    private final RubricScoringRule rubricRule = new RubricScoringRule(sessionJson);
    private final SkillAggregationService aggregation = new SkillAggregationService();
    private final VerdictService verdicts = new VerdictService();

    // ------------------------------------------------------------------
    // QCM
    // ------------------------------------------------------------------

    @Test
    void qcmSingleChoiceScoresFullOrZero() {
        EvaluationInput correct = qcmInput("SINGLE", List.of("o1"), List.of("o1"));
        QuestionEvaluation full = qcmRule.evaluate(correct);
        assertThat(full.status()).isEqualTo(QuestionEvaluationStatus.SCORED);
        assertThat(full.method()).isEqualTo(ScoringMethod.QCM_AUTO);
        assertThat(full.percent()).isEqualByComparingTo("100.00");
        assertThat(full.rawScore()).isEqualByComparingTo("10.00");
        assertThat(full.maxScore()).isEqualByComparingTo("10.00");

        QuestionEvaluation zero = qcmRule.evaluate(
                qcmInput("SINGLE", List.of("o1"), List.of("o2")));
        assertThat(zero.percent()).isEqualByComparingTo("0.00");
        assertThat(zero.rawScore()).isEqualByComparingTo("0.00");
        assertThat(zero.status()).isEqualTo(QuestionEvaluationStatus.SCORED);
    }

    @Test
    void qcmMultipleChoiceAppliesTheDocumentedPartialRule() {
        // Key {o1,o2,o3}; selection {o1,o2,o4}: (2 correct − 1 wrong) / 3.
        QuestionEvaluation partial = qcmRule.evaluate(
                qcmInput("MULTIPLE", List.of("o1", "o2", "o3"), List.of("o1", "o2", "o4")));
        assertThat(partial.percent()).isEqualByComparingTo("33.33");
        assertThat(partial.rawScore()).isEqualByComparingTo("3.33");

        // Selecting everything never pays: {o1..o4} vs key {o1,o2,o3} →
        // (3 − 1) / 3.
        QuestionEvaluation everything = qcmRule.evaluate(
                qcmInput("MULTIPLE", List.of("o1", "o2", "o3"),
                        List.of("o1", "o2", "o3", "o4")));
        assertThat(everything.percent()).isEqualByComparingTo("66.67");

        // More wrong than right clamps at zero.
        QuestionEvaluation clamped = qcmRule.evaluate(
                qcmInput("MULTIPLE", List.of("o1", "o2", "o3"), List.of("o1", "o4", "o5")));
        assertThat(clamped.percent()).isEqualByComparingTo("0.00");
    }

    @Test
    void qcmWithoutSelectionIsUnansweredZeroNotUnscored() {
        QuestionEvaluation unanswered = qcmRule.evaluate(qcmInput("SINGLE",
                List.of("o1"), List.of()));
        assertThat(unanswered.status()).isEqualTo(QuestionEvaluationStatus.UNANSWERED);
        assertThat(unanswered.method()).isEqualTo(ScoringMethod.NONE);
        assertThat(unanswered.rawScore()).isEqualByComparingTo("0.00");
        assertThat(unanswered.percent()).isEqualByComparingTo("0.00");

        QuestionEvaluation noAnswer = qcmRule.evaluate(new EvaluationInput(
                question(QuestionType.QCM),
                qcmVersion(List.of("o1"), "SINGLE"), null, null, null, 10));
        assertThat(noAnswer.status()).isEqualTo(QuestionEvaluationStatus.UNANSWERED);
    }

    // ------------------------------------------------------------------
    // QROC
    // ------------------------------------------------------------------

    @Test
    void qrocMatchesExactAndNormalizedAnswers() {
        assertThat(qrocRule.evaluate(qrocInput("Dependency injection")).percent())
                .isEqualByComparingTo("100.00");
        // Case + whitespace normalization, and accepted alternatives.
        assertThat(qrocRule.evaluate(qrocInput("  dependency   INJECTION ")).percent())
                .isEqualByComparingTo("100.00");
        assertThat(qrocRule.evaluate(qrocInput("di")).percent())
                .isEqualByComparingTo("100.00");
    }

    @Test
    void qrocWithoutDeterministicMatchGoesToManualReviewNeverAFabricatedZero() {
        QuestionEvaluation pending = qrocRule.evaluate(qrocInput("something else entirely"));
        assertThat(pending.status()).isEqualTo(QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED);
        assertThat(pending.rawScore()).isNull();
        assertThat(pending.percent()).isNull();
        assertThat(pending.maxScore()).isEqualByComparingTo("10.00");
    }

    @Test
    void qrocConsumesAManualRubricEvaluation() {
        ManualEvaluation manual = ManualEvaluation.create("01EVAL", 1L, 1L, 1L, 1L,
                "[]", new BigDecimal("7.00"), new BigDecimal("10.00"),
                new BigDecimal("70.00"), null, 9L, NOW);
        ReflectionTestUtils.setField(manual, "id", 42L);

        EvaluationInput input = new EvaluationInput(question(QuestionType.QROC),
                qrocVersion(), textAnswer("close but different"), null, manual, 10);
        QuestionEvaluation scored = qrocRule.evaluate(input);
        assertThat(scored.status()).isEqualTo(QuestionEvaluationStatus.SCORED);
        assertThat(scored.method()).isEqualTo(ScoringMethod.RUBRIC_MANUAL);
        assertThat(scored.percent()).isEqualByComparingTo("70.00");
        assertThat(scored.rawScore()).isEqualByComparingTo("7.00");
        assertThat(scored.evidence()).anyMatch(
                reference -> reference.manualEvaluationId() != null);
    }

    // ------------------------------------------------------------------
    // CODE / DEBUG
    // ------------------------------------------------------------------

    @Test
    void codeScoresThePassRatioOfTheLatestTerminalRun() {
        assertThat(codeRule.evaluate(codeInput(run(CodeRunStatus.COMPLETED, 10, 10)))
                .percent()).isEqualByComparingTo("100.00");

        QuestionEvaluation partial =
                codeRule.evaluate(codeInput(run(CodeRunStatus.TEST_FAILURE, 8, 10)));
        assertThat(partial.percent()).isEqualByComparingTo("80.00");
        assertThat(partial.rawScore()).isEqualByComparingTo("8.00");
        assertThat(partial.method()).isEqualTo(ScoringMethod.CODE_TESTS);

        assertThat(codeRule.evaluate(codeInput(run(CodeRunStatus.TEST_FAILURE, 0, 10)))
                .percent()).isEqualByComparingTo("0.00");
    }

    @Test
    void codeWithoutTestsScoresZeroButStaysScored() {
        // Compile error: terminal, candidate-attributable, no test summary.
        CodeRun compileError = run(CodeRunStatus.COMPILE_ERROR, null, null);
        QuestionEvaluation zero = codeRule.evaluate(codeInput(compileError));
        assertThat(zero.status()).isEqualTo(QuestionEvaluationStatus.SCORED);
        assertThat(zero.percent()).isEqualByComparingTo("0.00");
        assertThat(zero.evidence()).anyMatch(reference -> reference.codeRunId() != null);
    }

    @Test
    void codeWithoutUsableExecutionGoesToManualReview() {
        // Saved code but never run.
        QuestionEvaluation noRun = codeRule.evaluate(codeInput(null));
        assertThat(noRun.status()).isEqualTo(QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED);
        assertThat(noRun.percent()).isNull();

        // Infrastructure failure is never the candidate's zero.
        QuestionEvaluation systemError =
                codeRule.evaluate(codeInput(run(CodeRunStatus.SYSTEM_ERROR, null, null)));
        assertThat(systemError.status())
                .isEqualTo(QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED);
    }

    @Test
    void codeWithoutAnswerIsUnanswered() {
        EvaluationInput input = new EvaluationInput(question(QuestionType.CODE),
                codeVersion(), null, null, null, 10);
        assertThat(codeRule.evaluate(input).status())
                .isEqualTo(QuestionEvaluationStatus.UNANSWERED);
    }

    // ------------------------------------------------------------------
    // SYSTEM_DESIGN rubric
    // ------------------------------------------------------------------

    @Test
    void systemDesignRequiresARubricEvaluationAndThenConsumesIt() {
        EvaluationInput pendingInput = new EvaluationInput(question(QuestionType.SYSTEM_DESIGN),
                designVersion(), textAnswer("My architecture uses …"), null, null, 10);
        QuestionEvaluation pending = rubricRule.evaluate(pendingInput);
        assertThat(pending.status()).isEqualTo(QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED);
        assertThat(pending.percent()).isNull();

        ManualEvaluation manual = ManualEvaluation.create("01EVAL", 1L, 1L, 1L, 1L,
                "[]", new BigDecimal("16.00"), new BigDecimal("20.00"),
                new BigDecimal("78.50"), "Solid", 9L, NOW);
        ReflectionTestUtils.setField(manual, "id", 7L);
        QuestionEvaluation scored = rubricRule.evaluate(new EvaluationInput(
                question(QuestionType.SYSTEM_DESIGN), designVersion(),
                textAnswer("My architecture uses …"), null, manual, 10));
        assertThat(scored.percent()).isEqualByComparingTo("78.50");
        assertThat(scored.rawScore()).isEqualByComparingTo("7.85");
        assertThat(scored.method()).isEqualTo(ScoringMethod.RUBRIC_MANUAL);

        assertThat(rubricRule.evaluate(new EvaluationInput(
                question(QuestionType.SYSTEM_DESIGN), designVersion(), null, null, null, 10))
                .status()).isEqualTo(QuestionEvaluationStatus.UNANSWERED);
    }

    // ------------------------------------------------------------------
    // Skill aggregation & weighted totals
    // ------------------------------------------------------------------

    @Test
    void skillsAggregateWithConfiguredWeightsAndFixedPrecision() {
        Skill java = skill(1L, "java", "Java", "01SKILLJAVA");
        Skill algo = skill(2L, "algorithms", "Algorithms", "01SKILLALGO");

        // Java: 90% and 80% at equal points → 85%. Algorithms: 100%.
        List<QuestionContribution> contributions = List.of(
                new QuestionContribution(scored("90.00", 10), List.of(link(1L, "1"))),
                new QuestionContribution(scored("80.00", 10), List.of(link(1L, "1"))),
                new QuestionContribution(scored("100.00", 10), List.of(link(2L, "1"))));

        Aggregation result = aggregation.aggregate(contributions,
                Map.of(1L, java, 2L, algo),
                List.of(new ScoringJsonCodec.SkillWeightDoc("01SKILLJAVA",
                                new BigDecimal("0.75")),
                        new ScoringJsonCodec.SkillWeightDoc("01SKILLALGO",
                                new BigDecimal("0.25"))),
                Map.of("01SKILLJAVA", 1L, "01SKILLALGO", 2L));

        assertThat(result.complete()).isTrue();
        assertThat(result.skills()).hasSize(2);
        SkillAggregationService.SkillAggregate algoScore = result.skills().get(0);
        SkillAggregationService.SkillAggregate javaScore = result.skills().get(1);
        assertThat(algoScore.slug()).isEqualTo("algorithms");
        assertThat(algoScore.percent()).isEqualByComparingTo("100.00");
        assertThat(javaScore.percent()).isEqualByComparingTo("85.00");
        // Total = 85 × 0.75 + 100 × 0.25 = 88.75, exact.
        assertThat(result.totalPercent()).isEqualByComparingTo("88.75");
        assertThat(result.totalRaw()).isEqualByComparingTo("27.00");
        assertThat(result.totalMax()).isEqualByComparingTo("30.00");
        assertThat(result.evaluatedPercent()).isEqualByComparingTo("100.00");
    }

    @Test
    void pendingManualReviewMakesTotalsHonestlyPartial() {
        Skill java = skill(1L, "java", "Java", "01SKILLJAVA");
        List<QuestionContribution> contributions = List.of(
                new QuestionContribution(scored("90.00", 10), List.of(link(1L, "1"))),
                new QuestionContribution(pending(10), List.of(link(1L, "1"))));

        Aggregation result = aggregation.aggregate(contributions, Map.of(1L, java),
                null, Map.of());
        assertThat(result.complete()).isFalse();
        // Only the evaluated half counts; the pending question is excluded,
        // not treated as zero.
        assertThat(result.skills().get(0).percent()).isEqualByComparingTo("90.00");
        assertThat(result.skills().get(0).evaluatedPercent()).isEqualByComparingTo("50.00");
        assertThat(result.evaluatedPercent()).isEqualByComparingTo("50.00");
        assertThat(result.totalMax()).isEqualByComparingTo("20.00");
    }

    // ------------------------------------------------------------------
    // Verdicts
    // ------------------------------------------------------------------

    @Test
    void verdictsFollowTheVersionedThresholdsExactly() {
        ScoringJsonCodec.ThresholdsDoc thresholds = new ScoringJsonCodec.ThresholdsDoc(
                new BigDecimal("80.00"), new BigDecimal("60.00"));
        assertThat(verdicts.verdict(true, new BigDecimal("80.00"), thresholds))
                .isEqualTo(Verdict.HIRE);
        assertThat(verdicts.verdict(true, new BigDecimal("79.99"), thresholds))
                .isEqualTo(Verdict.MAYBE);
        assertThat(verdicts.verdict(true, new BigDecimal("60.00"), thresholds))
                .isEqualTo(Verdict.MAYBE);
        assertThat(verdicts.verdict(true, new BigDecimal("59.99"), thresholds))
                .isEqualTo(Verdict.NO_HIRE);
        assertThat(verdicts.verdict(false, new BigDecimal("95.00"), thresholds))
                .isEqualTo(Verdict.MANUAL_REVIEW);
        assertThat(verdicts.verdict(true, null, thresholds))
                .isEqualTo(Verdict.MANUAL_REVIEW);
    }

    // ------------------------------------------------------------------
    // Determinism (§42)
    // ------------------------------------------------------------------

    @Test
    void identicalInputsProduceIdenticalNumbersEveryTime() {
        EvaluationInput qcm = qcmInput("MULTIPLE", List.of("o1", "o2", "o3"),
                List.of("o1", "o3"));
        EvaluationInput code = codeInput(run(CodeRunStatus.TEST_FAILURE, 7, 9));

        QuestionEvaluation firstQcm = qcmRule.evaluate(qcm);
        QuestionEvaluation firstCode = codeRule.evaluate(code);
        for (int round = 0; round < 25; round++) {
            QuestionEvaluation nextQcm = qcmRule.evaluate(qcm);
            assertThat(nextQcm.rawScore()).isEqualTo(firstQcm.rawScore());
            assertThat(nextQcm.percent()).isEqualTo(firstQcm.percent());
            QuestionEvaluation nextCode = codeRule.evaluate(code);
            assertThat(nextCode.rawScore()).isEqualTo(firstCode.rawScore());
            assertThat(nextCode.percent()).isEqualTo(firstCode.percent());
        }
        // 7/9 must always round the same way at scale 2 (77.78).
        assertThat(firstCode.percent()).isEqualByComparingTo("77.78");
    }

    // ------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------

    private Question question(QuestionType type) {
        return Question.create("01QUESTION", 1L, type, AntiCheatLevel.MEDIUM, 1L, NOW);
    }

    private QuestionVersion version(String optionsJson, String answerKeyJson) {
        QuestionVersion version = QuestionVersion.draft(1L, 1, 1L, NOW);
        version.updateContent("Title", "Statement", 2, null, optionsJson, answerKeyJson,
                "{\"points\":10}", NOW);
        return version;
    }

    private QuestionVersion qcmVersion(List<String> correctIds, String mode) {
        String options = "{\"mode\":\"" + mode + "\",\"options\":["
                + "{\"id\":\"o1\",\"text\":\"A\"},{\"id\":\"o2\",\"text\":\"B\"},"
                + "{\"id\":\"o3\",\"text\":\"C\"},{\"id\":\"o4\",\"text\":\"D\"},"
                + "{\"id\":\"o5\",\"text\":\"E\"}]}";
        String key = "{\"correctOptionIds\":[" + correctIds.stream()
                .map(id -> "\"" + id + "\"")
                .reduce((left, right) -> left + "," + right).orElse("") + "]}";
        return version(options, key);
    }

    private QuestionVersion qrocVersion() {
        return version(null, "{\"expectedAnswer\":\"Dependency injection\","
                + "\"acceptedAnswers\":[\"DI\"],\"caseSensitive\":false}");
    }

    private QuestionVersion codeVersion() {
        return version(null, null);
    }

    private QuestionVersion designVersion() {
        return version(null, null);
    }

    private EvaluationInput qcmInput(String mode, List<String> correctIds,
            List<String> selectedIds) {
        String payload = "{\"selectedOptionIds\":[" + selectedIds.stream()
                .map(id -> "\"" + id + "\"")
                .reduce((left, right) -> left + "," + right).orElse("") + "]}";
        Answer answer = Answer.create(1L, 1L, 1L, 1, "QCM", payload, NOW);
        ReflectionTestUtils.setField(answer, "id", 11L);
        return new EvaluationInput(question(QuestionType.QCM),
                qcmVersion(correctIds, mode), answer, null, null, 10);
    }

    private EvaluationInput qrocInput(String text) {
        return new EvaluationInput(question(QuestionType.QROC), qrocVersion(),
                textAnswer(text), null, null, 10);
    }

    private EvaluationInput codeInput(CodeRun latestRun) {
        Answer answer = Answer.create(1L, 1L, 1L, 1, "CODE",
                "{\"language\":\"JAVA\",\"code\":\"class X {}\"}", NOW);
        ReflectionTestUtils.setField(answer, "id", 12L);
        return new EvaluationInput(question(QuestionType.CODE), codeVersion(), answer,
                latestRun, null, 10);
    }

    private Answer textAnswer(String text) {
        Answer answer = Answer.create(1L, 1L, 1L, 1, "QROC",
                "{\"text\":" + quote(text) + "}", NOW);
        ReflectionTestUtils.setField(answer, "id", 13L);
        return answer;
    }

    private CodeRun run(CodeRunStatus status, Integer passed, Integer total) {
        CodeRun run = CodeRun.queue("01RUN", 1L, 1L, 1L, 1L, 1L, 12L, "JAVA",
                "key", "bundle", "hash", "corr", NOW);
        ReflectionTestUtils.setField(run, "id", 21L);
        ReflectionTestUtils.setField(run, "status", status);
        if (passed != null && total != null) {
            ReflectionTestUtils.setField(run, "testResultJson",
                    "{\"total\":" + total + ",\"passed\":" + passed + ",\"failed\":"
                            + (total - passed) + ",\"hiddenTotal\":0,\"hiddenPassed\":0,"
                            + "\"cases\":[]}");
        }
        return run;
    }

    private QuestionEvaluation scored(String percent, int points) {
        BigDecimal max = new BigDecimal(points).setScale(2);
        BigDecimal fraction = new BigDecimal(percent)
                .divide(new BigDecimal("100"), 6, java.math.RoundingMode.HALF_UP);
        return new QuestionEvaluation(QuestionEvaluationStatus.SCORED, ScoringMethod.QCM_AUTO,
                fraction.multiply(max).setScale(2, java.math.RoundingMode.HALF_UP), max,
                new BigDecimal(percent), Map.of(), List.of());
    }

    private QuestionEvaluation pending(int points) {
        return new QuestionEvaluation(QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED,
                ScoringMethod.NONE, null, new BigDecimal(points).setScale(2), null,
                Map.of(), List.of());
    }

    private Skill skill(Long id, String slug, String name, String publicId) {
        Skill skill = Skill.create(publicId, 1L, name, null, null, NOW);
        ReflectionTestUtils.setField(skill, "id", id);
        assertThat(skill.getSlug()).isEqualTo(slug);
        return skill;
    }

    private QuestionSkill link(Long skillId, String weight) {
        return new QuestionSkill(1L, skillId, new BigDecimal(weight));
    }

    private static String quote(String value) {
        return "\"" + value.replace("\"", "\\\"") + "\"";
    }
}
