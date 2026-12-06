package com.acadelys.aia.question.domain;

/**
 * How a pipeline step consumes its bound questions (architecture doc §7).
 * FIXED: candidates get exactly the listed questions in the listed order.
 * POOL: a future session engine draws {@code poolSize} questions from the
 * bound pool — the pool itself is stored deterministically; no randomness
 * exists in this phase.
 */
public enum QuestionSelectionMode {
    FIXED,
    POOL
}
