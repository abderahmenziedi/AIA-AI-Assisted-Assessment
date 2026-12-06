package com.acadelys.aia.scoring.domain;

/**
 * Which explicit rule produced a question score. Stored on every question
 * score so a report always says HOW a number was obtained — never "the
 * system decided".
 */
public enum ScoringMethod {

    /** QCM answer compared against the versioned answer key. */
    QCM_AUTO,

    /** QROC text matched an accepted answer after normalization. */
    QROC_AUTO,

    /** Test pass ratio of the latest terminal code run. */
    CODE_TESTS,

    /** Human rubric evaluation consumed as evidence. */
    RUBRIC_MANUAL,

    /** No rule ran (unanswered / pending manual review). */
    NONE
}
