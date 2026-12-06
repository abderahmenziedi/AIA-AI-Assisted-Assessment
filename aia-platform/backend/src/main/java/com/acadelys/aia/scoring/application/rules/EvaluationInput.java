package com.acadelys.aia.scoring.application.rules;

import com.acadelys.aia.execution.domain.CodeRun;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.scoring.domain.ManualEvaluation;
import com.acadelys.aia.session.domain.Answer;

/**
 * Everything a scoring rule may look at — exclusively IMMUTABLE evidence
 * (§22): the pinned question version, the frozen answer snapshot, the
 * latest terminal code run and an optional reviewer rubric evaluation.
 * Rules never see repositories, clocks or configuration they could drift
 * on; {@code maxPoints} is already resolved from the version's grading
 * spec (or the configured default).
 */
public record EvaluationInput(
        Question question,
        QuestionVersion version,
        Answer answer,
        CodeRun latestRun,
        ManualEvaluation manualEvaluation,
        int maxPoints) {
}
