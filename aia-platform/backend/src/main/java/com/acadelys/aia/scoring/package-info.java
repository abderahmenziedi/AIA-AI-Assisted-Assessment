/**
 * Deterministic scoring &amp; evaluation engine (architecture doc §13,
 * roadmap phase P9). Evidence first: every score is traceable to concrete
 * immutable records (frozen answers, code runs, rubric evaluations), the
 * rules are explicit strategy classes, all arithmetic is BigDecimal, and
 * results are append-only snapshots that embed the exact versioned
 * configuration they used — same inputs, same result, forever.
 */
package com.acadelys.aia.scoring;
