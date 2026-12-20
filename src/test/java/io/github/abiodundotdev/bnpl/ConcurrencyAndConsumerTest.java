package io.github.abiodundotdev.bnpl;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.github.abiodundotdev.bnpl.api.Dtos;
import io.github.abiodundotdev.bnpl.api.PlanService;
import io.github.abiodundotdev.bnpl.domain.PlanRuleException;
import io.github.abiodundotdev.bnpl.domain.PlanType;
import io.github.abiodundotdev.bnpl.payments.PaymentsConsumer;
import io.github.abiodundotdev.bnpl.persistence.PlanRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class ConcurrencyAndConsumerTest {
    @Autowired PlanService service;
    @Autowired PlanRepository plans;
    @Autowired PaymentsConsumer consumer;
    @MockitoBean KafkaTemplate<String, String> kafka;

    private static Dtos.CreatePlan order(String customer, String amount) {
        return new Dtos.CreatePlan(customer, "mer-1", "ORD-" + UUID.randomUUID(), new BigDecimal(amount), "NGN", PlanType.PAY_IN_4);
    }

    @Test
    void parallel_checkouts_for_one_customer_never_exceed_the_limit() throws Exception {
        // limit 500,000; 12 parallel orders of 60,000: exactly 8 fit.
        var pool = Executors.newFixedThreadPool(12);
        var start = new CountDownLatch(1);
        var ok = new AtomicInteger();
        var declined = new AtomicInteger();
        var futures = new ArrayList<Future<?>>();
        for (int i = 0; i < 12; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                try { service.create(UUID.randomUUID().toString(), order("cus-race", "60000")); ok.incrementAndGet(); }
                catch (PlanRuleException e) { declined.incrementAndGet(); }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertThat(ok.get()).isEqualTo(8);
        assertThat(declined.get()).isEqualTo(4);
        assertThat(plans.outstandingForCustomer("cus-race")).isEqualByComparingTo("480000");
    }

    @Test
    void payment_events_are_applied_once_even_when_redelivered() throws Exception {
        var plan = service.create(UUID.randomUUID().toString(), order("cus-pay", "4000")).plan();
        var msg = """
            {"eventId":"pay-1","planId":"%s","amount":1000,"currency":"NGN","paidAt":"2026-03-01T10:00:00Z"}
            """.formatted(plan.id());
        assertThat(consumer.onMessage(msg)).isEqualTo(PaymentsConsumer.Outcome.APPLIED);
        assertThat(consumer.onMessage(msg)).isEqualTo(PaymentsConsumer.Outcome.DUPLICATE);
        assertThat(service.get(plan.id()).outstanding()).isEqualByComparingTo("3000");
    }

    @Test
    void malformed_payment_events_are_rejected_for_the_dead_letter_topic() {
        assertThatThrownBy(() -> consumer.onMessage("{oops")).isInstanceOf(JsonProcessingException.class);
        assertThatThrownBy(() -> consumer.onMessage("{\"eventId\":\"x\"}")).isInstanceOf(PaymentsConsumer.InvalidPaymentException.class);
    }
}
