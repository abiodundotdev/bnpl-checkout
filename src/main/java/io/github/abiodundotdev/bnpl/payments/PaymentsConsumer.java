package io.github.abiodundotdev.bnpl.payments;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.abiodundotdev.bnpl.api.PlanService;
import java.time.Clock;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies repayments from the payment gateway's topic. The message key is the plan id, so one plan's payments are
 * consumed in order. The inbox row and the plan update commit together: a redelivered message is skipped, and a
 * crash before commit simply means the message is processed again.
 */
@Component
public class PaymentsConsumer {
    public enum Outcome { APPLIED, DUPLICATE }

    private final ObjectMapper json;
    private final PlanService plans;
    private final ProcessedEventRepository inbox;
    private final Clock clock;

    public PaymentsConsumer(ObjectMapper json, PlanService plans, ProcessedEventRepository inbox, Clock clock) {
        this.json = json;
        this.plans = plans;
        this.inbox = inbox;
        this.clock = clock;
    }

    @KafkaListener(topics = "${bnpl.payments-topic:payments.received}", concurrency = "3")
    @Transactional
    public Outcome onMessage(String payload) throws JsonProcessingException {
        var p = json.readValue(payload, PaymentReceived.class);
        if (p.eventId() == null || p.planId() == null || p.amount() == null) throw new InvalidPaymentException(payload);
        if (inbox.existsById(p.eventId())) return Outcome.DUPLICATE;
        plans.pay(p.planId(), p.amount());
        inbox.save(new ProcessedEvent(p.eventId(), clock.instant()));
        return Outcome.APPLIED;
    }

    public static class InvalidPaymentException extends RuntimeException {
        public InvalidPaymentException(String payload) { super("Payment event is missing required fields: " + payload); }
    }
}
