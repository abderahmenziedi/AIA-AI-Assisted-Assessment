package com.acadelys.aia.scoring.application.rules;

import com.acadelys.aia.question.domain.QuestionType;

/**
 * One explicit, deterministic scoring strategy (§29). Rules are pure with
 * respect to their input: no repositories, no clock, no randomness, no
 * external calls — the same {@link EvaluationInput} always yields the same
 * {@link QuestionEvaluation}. When a rule cannot score deterministically it
 * returns {@code MANUAL_REVIEW_REQUIRED}; it never invents a number.
 */
public interface QuestionScoringRule {

    /** Whether this rule evaluates the given question type. */
    boolean supports(QuestionType type);

    /** Evaluates one question against its immutable evidence. */
    QuestionEvaluation evaluate(EvaluationInput input);
}
