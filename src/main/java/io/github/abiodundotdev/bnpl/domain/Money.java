package io.github.abiodundotdev.bnpl.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Money helpers: BigDecimal at scale 2 with banker's rounding, never double. */
public final class Money {
    private Money() {}

    public static BigDecimal of(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_EVEN);
    }

    public static BigDecimal of(String v) {
        return of(new BigDecimal(v));
    }

    public static boolean positive(BigDecimal v) {
        return v != null && v.signum() > 0;
    }
}
