package io.github.abiodundotdev.bnpl.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "instalments")
public class Instalment {
    public enum Status { DUE, PAID, WAIVED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id")
    private Plan plan;

    @Column(name = "instalment_no")
    private int number;
    private LocalDate dueDate;
    private BigDecimal amount;
    private BigDecimal paid = BigDecimal.ZERO.setScale(2);

    @Enumerated(EnumType.STRING)
    private Status status = Status.DUE;

    protected Instalment() {}

    Instalment(Plan plan, int number, LocalDate dueDate, BigDecimal amount) {
        this.plan = plan;
        this.number = number;
        this.dueDate = dueDate;
        this.amount = Money.of(amount);
    }

    public BigDecimal outstanding() { return amount.subtract(paid); }

    /** Applies up to the outstanding amount and returns what was used. */
    BigDecimal pay(BigDecimal value) {
        var used = value.min(outstanding());
        paid = paid.add(used);
        if (outstanding().signum() == 0) status = Status.PAID;
        return used;
    }

    /** Reduces what is owed (refund) and returns the reduction applied. */
    BigDecimal reduce(BigDecimal value) {
        var cut = value.min(outstanding());
        amount = amount.subtract(cut);
        if (outstanding().signum() == 0) status = paid.signum() == 0 ? Status.WAIVED : Status.PAID;
        return cut;
    }

    public int getNumber() { return number; }
    public LocalDate getDueDate() { return dueDate; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getPaid() { return paid; }
    public Status getStatus() { return status; }
}
