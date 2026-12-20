package io.github.abiodundotdev.bnpl.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** A Buy Now Pay Later plan created at checkout. Holds its schedule and the money rules that change it. */
@Entity
@Table(name = "plans")
public class Plan {
    public enum Status { ACTIVE, COMPLETED, REFUNDED }

    @Id
    private UUID id;
    private String customerId;
    private String merchantId;
    private String orderReference;
    private String currency;

    @Enumerated(EnumType.STRING)
    private PlanType type;

    private BigDecimal purchaseAmount;
    private BigDecimal feeAmount;
    /** What the merchant is paid: purchase amount less the merchant discount rate (MDR). */
    private BigDecimal merchantSettlement;
    private BigDecimal refundedAmount = BigDecimal.ZERO.setScale(2);
    /** Money the customer already paid that a refund pushed above what they now owe. */
    private BigDecimal customerRefundDue = BigDecimal.ZERO.setScale(2);

    @Enumerated(EnumType.STRING)
    private Status status = Status.ACTIVE;
    private Instant createdAt;

    @Version
    private long version;

    @OneToMany(mappedBy = "plan", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("number")
    private List<Instalment> instalments = new ArrayList<>();

    protected Plan() {}

    public static Plan create(String customerId, String merchantId, String orderReference, String currency,
                              PlanType type, BigDecimal purchaseAmount, BigDecimal merchantDiscountRate,
                              LocalDate purchaseDate, Instant now) {
        if (!Money.positive(purchaseAmount)) throw new PlanRuleException("Purchase amount must be positive.");
        var p = new Plan();
        p.id = UUID.randomUUID();
        p.customerId = customerId;
        p.merchantId = merchantId;
        p.orderReference = orderReference;
        p.currency = currency.toUpperCase();
        p.type = type;
        p.purchaseAmount = Money.of(purchaseAmount);
        p.feeAmount = Money.of(p.purchaseAmount.multiply(new BigDecimal(type.monthlyFeeRate)).multiply(BigDecimal.valueOf(type.instalments)));
        p.merchantSettlement = Money.of(p.purchaseAmount.subtract(p.purchaseAmount.multiply(merchantDiscountRate)));
        p.createdAt = now;
        var amounts = split(p.purchaseAmount.add(p.feeAmount), type.instalments);
        for (int n = 1; n <= type.instalments; n++)
            p.instalments.add(new Instalment(p, n, type.dueDate(purchaseDate, n), amounts.get(n - 1)));
        return p;
    }

    /** Splits a total into equal parts; the leftover cents go on the first instalment so the parts always sum exactly. */
    public static List<BigDecimal> split(BigDecimal total, int parts) {
        var base = total.divide(BigDecimal.valueOf(parts), 2, RoundingMode.DOWN);
        var remainder = total.subtract(base.multiply(BigDecimal.valueOf(parts)));
        var out = new ArrayList<BigDecimal>();
        for (int i = 0; i < parts; i++) out.add(i == 0 ? base.add(remainder) : base);
        return out;
    }

    /** Pays the oldest unpaid instalments first. Returns the amount that could not be applied (overpayment). */
    public BigDecimal applyPayment(BigDecimal amount) {
        if (status != Status.ACTIVE) throw new PlanRuleException("Plan is " + status + ".");
        if (!Money.positive(amount)) throw new PlanRuleException("Payment must be positive.");
        var left = Money.of(amount);
        for (var i : instalments) {
            if (left.signum() == 0) break;
            if (i.getStatus() == Instalment.Status.DUE) left = left.subtract(i.pay(left));
        }
        refreshStatus();
        return left;
    }

    /**
     * Merchant refund (full or partial return). The refund cuts what the customer still owes, starting with the
     * last instalment, so near-term payments stay as agreed. Anything above the unpaid balance is owed back to the
     * customer, because they had already paid it.
     */
    public BigDecimal refund(BigDecimal amount) {
        var value = Money.of(amount);
        if (!Money.positive(value)) throw new PlanRuleException("Refund must be positive.");
        if (refundedAmount.add(value).compareTo(purchaseAmount) > 0) throw new PlanRuleException("Refunds cannot exceed the purchase amount.");
        refundedAmount = refundedAmount.add(value);
        var left = value;
        var fullRefund = refundedAmount.compareTo(purchaseAmount) == 0;
        var newest = instalments.stream().sorted(Comparator.comparingInt(Instalment::getNumber).reversed()).toList();
        for (var i : newest) {
            if (left.signum() == 0) break;
            if (i.getStatus() == Instalment.Status.DUE) left = left.subtract(i.reduce(left));
        }
        if (fullRefund) {
            // Return of the whole order: the fee is waived too, and any fee already paid goes back.
            for (var i : newest) if (i.getStatus() == Instalment.Status.DUE) i.reduce(i.outstanding());
            var paidTotal = instalments.stream().map(Instalment::getPaid).reduce(BigDecimal.ZERO, BigDecimal::add);
            customerRefundDue = Money.of(paidTotal);
            status = Status.REFUNDED;
        } else {
            customerRefundDue = customerRefundDue.add(left);
            refreshStatus();
        }
        return customerRefundDue;
    }

    public BigDecimal outstanding() {
        return instalments.stream().map(Instalment::outstanding).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }

    private void refreshStatus() {
        if (status == Status.ACTIVE && outstanding().signum() == 0) status = Status.COMPLETED;
    }

    public UUID getId() { return id; }
    public String getCustomerId() { return customerId; }
    public String getMerchantId() { return merchantId; }
    public String getOrderReference() { return orderReference; }
    public String getCurrency() { return currency; }
    public PlanType getType() { return type; }
    public BigDecimal getPurchaseAmount() { return purchaseAmount; }
    public BigDecimal getFeeAmount() { return feeAmount; }
    public BigDecimal getMerchantSettlement() { return merchantSettlement; }
    public BigDecimal getRefundedAmount() { return refundedAmount; }
    public BigDecimal getCustomerRefundDue() { return customerRefundDue; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public List<Instalment> getInstalments() { return instalments; }
}
