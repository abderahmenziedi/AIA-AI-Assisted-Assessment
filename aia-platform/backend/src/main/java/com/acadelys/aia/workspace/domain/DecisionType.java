package com.acadelys.aia.workspace.domain;

/**
 * Final hiring signals a recruiter can record on an application (P10 §19).
 * Deliberately the same vocabulary as the P9 scoring verdicts so a decision
 * can always be read against the calculated verdict — but stored apart:
 * the verdict is what the evidence says, the decision is what the humans
 * decided.
 */
public enum DecisionType {

    HIRE,
    MAYBE,
    NO_HIRE
}
