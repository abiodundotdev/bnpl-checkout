package io.github.abiodundotdev.bnpl.api;

import io.github.abiodundotdev.bnpl.BnplProperties;
import io.github.abiodundotdev.bnpl.domain.Plan;
import io.github.abiodundotdev.bnpl.domain.PlanRuleException;
import io.github.abiodundotdev.bnpl.outbox.OutboxWriter;
import io.github.abiodundotdev.bnpl.persistence.CustomerLocks;
import io.github.abiodundotdev.bnpl.persistence.IdempotencyRecord;
import io.github.abiodundotdev.bnpl.persistence.IdempotencyRepository;
import io.github.abiodundotdev.bnpl.persistence.PlanRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PlanService {
    /** Views are built inside the transaction, so the lazy schedule is loaded while the session is open. */
    public record Created(Dtos.PlanView plan, boolean replayed) {}

    private final PlanRepository plans;
    private final IdempotencyRepository keys;
    private final OutboxWriter outbox;
    private final BnplProperties props;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final CustomerLocks customerLocks;
    private final TransactionTemplate tx;

    public PlanService(PlanRepository plans, IdempotencyRepository keys, OutboxWriter outbox, BnplProperties props, Clock clock,
                       MeterRegistry metrics, CustomerLocks customerLocks, PlatformTransactionManager txManager) {
        this.customerLocks = customerLocks;
        this.tx = new TransactionTemplate(txManager);
        this.plans = plans;
        this.keys = keys;
        this.outbox = outbox;
        this.props = props;
        this.clock = clock;
        this.metrics = metrics;
    }

    /** Not transactional itself: the lock row is ensured first, then the critical section runs in one transaction. */
    public Created create(String idempotencyKey, Dtos.CreatePlan req) {
        customerLocks.ensureExists(req.customerId());
        return tx.execute(status -> createLocked(idempotencyKey, req));
    }

    private Created createLocked(String idempotencyKey, Dtos.CreatePlan req) {
        var hash = hash(req.toString());
        var previous = keys.findById(idempotencyKey);
        if (previous.isPresent()) {
            if (!previous.get().getRequestHash().equals(hash))
                throw new PlanRuleException("Idempotency-Key was already used with a different request.");
            return new Created(Dtos.PlanView.of(plans.findById(previous.get().getPlanId()).orElseThrow()), true);
        }

        if (req.amount().compareTo(props.maxOrderAmount()) > 0) throw new PlanRuleException("Order is above the BNPL maximum.");
        // Serialise checkouts per customer: the limit check and the insert below happen as one critical section.
        customerLocks.acquire(req.customerId());
        var exposure = plans.outstandingForCustomer(req.customerId());
        if (exposure.add(req.amount()).compareTo(props.customerLimit()) > 0) {
            metrics.counter("bnpl.plans.declined", "reason", "limit").increment();
            throw new PlanRuleException("Customer spending limit would be exceeded.");
        }

        var plan = Plan.create(req.customerId(), req.merchantId(), req.orderReference(), req.currency(), req.type(),
                req.amount(), props.merchantDiscountRate(), LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC), clock.instant());
        plans.save(plan);
        keys.save(new IdempotencyRecord(idempotencyKey, hash, plan.getId(), clock.instant()));
        outbox.write(plan.getId().toString(), "PlanCreated", Map.of(
                "planId", plan.getId(), "customerId", plan.getCustomerId(), "merchantId", plan.getMerchantId(),
                "orderReference", plan.getOrderReference(), "amount", plan.getPurchaseAmount(),
                "merchantSettlement", plan.getMerchantSettlement(), "currency", plan.getCurrency(), "type", plan.getType()));
        metrics.counter("bnpl.plans.created", "type", plan.getType().name()).increment();
        return new Created(Dtos.PlanView.of(plan), false);
    }

    @Transactional
    public Dtos.PlanView pay(UUID id, BigDecimal amount) {
        var plan = load(id);
        var overpaid = plan.applyPayment(amount);
        outbox.write(id.toString(), "PaymentApplied", Map.of("planId", id, "amount", amount, "overpaid", overpaid, "outstanding", plan.outstanding()));
        if (plan.getStatus() == Plan.Status.COMPLETED) outbox.write(id.toString(), "PlanCompleted", Map.of("planId", id));
        return Dtos.PlanView.of(plan);
    }

    @Transactional
    public Dtos.PlanView refund(UUID id, BigDecimal amount) {
        var plan = load(id);
        var due = plan.refund(amount);
        outbox.write(id.toString(), "PlanRefunded", Map.of("planId", id, "amount", amount, "customerRefundDue", due, "status", plan.getStatus()));
        return Dtos.PlanView.of(plan);
    }

    @Transactional(readOnly = true)
    public Dtos.PlanView get(UUID id) {
        return Dtos.PlanView.of(load(id));
    }

    private Plan load(UUID id) {
        return plans.findById(id).orElseThrow(() -> new PlanNotFoundException(id));
    }

    private static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static class PlanNotFoundException extends RuntimeException {
        public PlanNotFoundException(UUID id) { super("Plan " + id + " not found."); }
    }
}
