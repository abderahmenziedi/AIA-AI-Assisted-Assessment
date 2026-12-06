package com.acadelys.aia.scoring.domain;

/**
 * Evaluation outcome of one question inside one calculation. "Score = 0"
 * and "not scored" are deliberately different states (§27): an unanswered
 * question scores zero deterministically, while a question awaiting manual
 * review has NO score at all.
 */
public enum QuestionEvaluationStatus {

    /** Deterministically evaluated (auto rule or consumed manual rubric). */
    SCORED,

    /** No deterministic rule applies and no manual evaluation exists yet. */
    MANUAL_REVIEW_REQUIRED,

    /** The candidate never answered — scores zero by explicit rule. */
    UNANSWERED
}
