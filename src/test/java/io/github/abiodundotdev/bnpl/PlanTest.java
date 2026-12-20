package io.github.abiodundotdev.bnpl;

import static org.assertj.core.api.Assertions.*;

import io.github.abiodundotdev.bnpl.domain.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PlanTest {
    private static final LocalDate DAY = LocalDate.of(2026, 3, 2);

    private static Plan plan(PlanType type, String amount) {
        return Plan.create("cus-1", "mer-1", "ORD-1", "ngn", type, new BigDecimal(amount), new BigDecimal("0.04"), DAY, Instant.EPOCH);
    }

    @Test
    void pay_in_4_splits_exactly_with_leftover_cents_on_the_first_instalment() {
        var p = plan(PlanType.PAY_IN_4, "100.01");
        assertThat(p.getInstalments()).extracting(Instalment::getAmount)
                .containsExactly(Money.of("25.01"), Money.of("25.00"), Money.of("25.00"), Money.of("25.00"))
                .doesNotContainNull();
        assertThat(p.getInstalments()).extracting(Instalment::getDueDate)
                .containsExactly(DAY, DAY.plusWeeks(2), DAY.plusWeeks(4), DAY.plusWeeks(6));
        assertThat(p.getFeeAmount()).isEqualByComparingTo("0");
        assertThat(p.getMerchantSettlement()).isEqualByComparingTo("96.01");
    }

    @Test
    void monthly_plan_adds_a_flat_monthly_fee() {
        var p = plan(PlanType.MONTHLY_3, "90000");
        assertThat(p.getFeeAmount()).isEqualByComparingTo("4050.00"); // 1.5% x 3 months
        assertThat(p.outstanding()).isEqualByComparingTo("94050.00");
        assertThat(p.getInstalments().get(0).getDueDate()).isEqualTo(DAY.plusMonths(1));
    }

    @Test
    void payments_clear_the_oldest_instalment_first_and_complete_the_plan() {
        var p = plan(PlanType.PAY_IN_4, "400");
        assertThat(p.applyPayment(new BigDecimal("150"))).isEqualByComparingTo("0");
        assertThat(p.getInstalments().get(0).getStatus()).isEqualTo(Instalment.Status.PAID);
        assertThat(p.getInstalments().get(1).getPaid()).isEqualByComparingTo("50");
        assertThat(p.applyPayment(new BigDecimal("300"))).isEqualByComparingTo("50"); // overpayment returned
        assertThat(p.getStatus()).isEqualTo(Plan.Status.COMPLETED);
        assertThatThrownBy(() -> p.applyPayment(BigDecimal.ONE)).isInstanceOf(PlanRuleException.class);
    }

    @Test
    void partial_refund_cuts_the_last_instalments_first() {
        var p = plan(PlanType.PAY_IN_4, "400");
        p.applyPayment(new BigDecimal("100"));
        p.refund(new BigDecimal("150"));
        assertThat(p.getInstalments()).extracting(Instalment::getAmount)
                .containsExactly(Money.of("100"), Money.of("100"), Money.of("50"), Money.of("0"));
        assertThat(p.getInstalments().get(3).getStatus()).isEqualTo(Instalment.Status.WAIVED);
        assertThat(p.outstanding()).isEqualByComparingTo("150");
        assertThat(p.getCustomerRefundDue()).isEqualByComparingTo("0");
    }

    @Test
    void refund_above_the_unpaid_balance_is_owed_back_to_the_customer() {
        var p = plan(PlanType.PAY_IN_4, "400");
        p.applyPayment(new BigDecimal("300"));
        p.refund(new BigDecimal("250"));
        assertThat(p.outstanding()).isEqualByComparingTo("0");
        assertThat(p.getCustomerRefundDue()).isEqualByComparingTo("150");
        assertThat(p.getStatus()).isEqualTo(Plan.Status.COMPLETED);
    }

    @Test
    void full_refund_waives_the_fee_and_returns_everything_paid() {
        var p = plan(PlanType.MONTHLY_3, "3000");
        p.applyPayment(new BigDecimal("1045")); // first instalment including fee
        p.refund(new BigDecimal("3000"));
        assertThat(p.getStatus()).isEqualTo(Plan.Status.REFUNDED);
        assertThat(p.outstanding()).isEqualByComparingTo("0");
        assertThat(p.getCustomerRefundDue()).isEqualByComparingTo("1045");
        assertThatThrownBy(() -> p.refund(BigDecimal.ONE)).isInstanceOf(PlanRuleException.class);
    }
}
