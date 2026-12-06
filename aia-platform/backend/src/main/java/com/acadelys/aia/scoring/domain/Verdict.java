package com.acadelys.aia.scoring.domain;

/**
 * Hiring signal derived from the weighted total against the versioned
 * thresholds of the scoring configuration (architecture doc §13.5).
 * {@code MANUAL_REVIEW} means the assessment still contains questions the
 * engine refuses to score automatically — a final verdict would be a lie.
 */
public enum Verdict {
    HIRE,
    MAYBE,
    NO_HIRE,
    MANUAL_REVIEW
}
