package com.acadelys.aia.scoring.application;

import com.acadelys.aia.scoring.application.ScoringJsonCodec.ThresholdsDoc;
import com.acadelys.aia.scoring.domain.Verdict;
import java.math.BigDecimal;
import org.springframework.stereotype.Service;

/**
 * Verdict derivation (§18): a pure threshold comparison against the
 * VERSIONED configuration of the calculation — business thresholds never
 * live in controllers. An incomplete evaluation is always
 * {@code MANUAL_REVIEW}; the engine refuses to output a hiring signal that
 * pretends unreviewed evidence does not exist (§19).
 */
@Service
public class VerdictService {

    /** The verdict for one calculation outcome. */
    public Verdict verdict(boolean complete, BigDecimal totalPercent, ThresholdsDoc thresholds) {
        if (!complete || totalPercent == null) {
            return Verdict.MANUAL_REVIEW;
        }
        if (totalPercent.compareTo(thresholds.hire()) >= 0) {
            return Verdict.HIRE;
        }
        if (totalPercent.compareTo(thresholds.maybe()) >= 0) {
            return Verdict.MAYBE;
        }
        return Verdict.NO_HIRE;
    }
}
