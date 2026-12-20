package io.github.abiodundotdev.bnpl.domain;

import java.time.LocalDate;

/**
 * The products offered at checkout.
 * PAY_IN_4: four interest-free instalments, the first at checkout and the rest every two weeks.
 * MONTHLY_3 / MONTHLY_6: monthly instalments with a flat monthly fee on the financed amount.
 */
public enum PlanType {
    PAY_IN_4(4, true, "0.00"),
    MONTHLY_3(3, false, "0.015"),
    MONTHLY_6(6, false, "0.015");

    public final int instalments;
    public final boolean firstAtCheckout;
    public final String monthlyFeeRate;

    PlanType(int instalments, boolean firstAtCheckout, String monthlyFeeRate) {
        this.instalments = instalments;
        this.firstAtCheckout = firstAtCheckout;
        this.monthlyFeeRate = monthlyFeeRate;
    }

    public LocalDate dueDate(LocalDate purchaseDate, int number) {
        if (this == PAY_IN_4) return purchaseDate.plusWeeks(2L * (number - 1));
        return purchaseDate.plusMonths(number);
    }
}
