package com.acadelys.aia.scoring.application.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The single arithmetic authority of the scoring engine (§17). Every rule
 * and aggregation goes through these helpers: {@link BigDecimal} with fixed
 * scales and HALF_UP rounding, so the same inputs always produce the same
 * digits — a verdict can never flip because of floating-point drift.
 */
public final class ScoreMath {

    /** Scale of stored percents and point values. */
    public static final int SCALE = 2;

    /** Internal scale of intermediate divisions. */
    public static final int MATH_SCALE = 6;

    public static final BigDecimal HUNDRED = new BigDecimal("100");

    private ScoreMath() {
    }

    /** {@code numerator / denominator} at the internal math scale. */
    public static BigDecimal fraction(BigDecimal numerator, BigDecimal denominator) {
        return numerator.divide(denominator, MATH_SCALE, RoundingMode.HALF_UP);
    }

    /** A 0..1 fraction rendered as a 0..100 percent (scale 2). */
    public static BigDecimal percentOf(BigDecimal fractionValue) {
        return fractionValue.multiply(HUNDRED).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** Points earned: {@code fraction × maxPoints} (scale 2). */
    public static BigDecimal pointsOf(BigDecimal fractionValue, BigDecimal maxPoints) {
        return fractionValue.multiply(maxPoints).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** Canonical scale-2 form of any stored score value. */
    public static BigDecimal scaled(BigDecimal value) {
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
