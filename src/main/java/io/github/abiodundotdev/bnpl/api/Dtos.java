package io.github.abiodundotdev.bnpl.api;

import io.github.abiodundotdev.bnpl.domain.Instalment;
import io.github.abiodundotdev.bnpl.domain.Plan;
import io.github.abiodundotdev.bnpl.domain.PlanType;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class Dtos {
    private Dtos() {}

    public record CreatePlan(
            @NotBlank String customerId,
            @NotBlank String merchantId,
            @NotBlank String orderReference,
            @NotNull @DecimalMin(value = "1.00") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @NotBlank @Size(min = 3, max = 3) String currency,
            @NotNull PlanType type) {}

    public record MoneyRequest(@NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount) {}

    public record InstalmentView(int number, LocalDate dueDate, BigDecimal amount, BigDecimal paid, Instalment.Status status) {}

    public record PlanView(UUID id, String customerId, String merchantId, String orderReference, PlanType type, String currency,
                           BigDecimal purchaseAmount, BigDecimal feeAmount, BigDecimal merchantSettlement, BigDecimal outstanding,
                           BigDecimal refundedAmount, BigDecimal customerRefundDue, Plan.Status status, List<InstalmentView> schedule) {
        public static PlanView of(Plan p) {
            return new PlanView(p.getId(), p.getCustomerId(), p.getMerchantId(), p.getOrderReference(), p.getType(), p.getCurrency(),
                    p.getPurchaseAmount(), p.getFeeAmount(), p.getMerchantSettlement(), p.outstanding(), p.getRefundedAmount(),
                    p.getCustomerRefundDue(), p.getStatus(),
                    p.getInstalments().stream().map(i -> new InstalmentView(i.getNumber(), i.getDueDate(), i.getAmount(), i.getPaid(), i.getStatus())).toList());
        }
    }
}
