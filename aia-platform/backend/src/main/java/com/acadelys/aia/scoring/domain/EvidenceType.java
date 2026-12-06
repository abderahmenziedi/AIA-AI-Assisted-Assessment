package com.acadelys.aia.scoring.domain;

/** Kind of concrete record a score evidence link points at. */
public enum EvidenceType {

    /** The candidate's frozen answer snapshot. */
    ANSWER,

    /** One immutable code execution record with its test outcome. */
    CODE_RUN,

    /** A reviewer's rubric evaluation. */
    MANUAL_EVALUATION
}
