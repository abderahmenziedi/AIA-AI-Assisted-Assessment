package com.acadelys.aia.scoring.domain;

/**
 * Persisted state of one score result row. The API-level score state of an
 * application additionally includes {@code NOT_STARTED} (no row yet) and
 * {@code CALCULATING} (reserved for a future async path — the P9 engine
 * calculates synchronously); those never persist because a calculation
 * either commits a terminal row or nothing.
 */
public enum ScoreResultStatus {

    /** Every question evaluated deterministically; the verdict is final. */
    COMPLETED,

    /**
     * At least one question needs a human rubric evaluation. Totals are
     * PARTIAL (computed over the evaluated share) — never presented as a
     * final score.
     */
    MANUAL_REVIEW_REQUIRED,

    /** The calculation could not produce a result (kept for diagnosis). */
    FAILED
}
