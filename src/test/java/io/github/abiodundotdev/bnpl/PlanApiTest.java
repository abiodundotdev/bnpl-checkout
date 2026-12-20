package io.github.abiodundotdev.bnpl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.abiodundotdev.bnpl.outbox.OutboxRelay;
import io.github.abiodundotdev.bnpl.outbox.OutboxRepository;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlanApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired OutboxRelay relay;
    @Autowired OutboxRepository outbox;
    @MockitoBean KafkaTemplate<String, String> kafka;

    private String body(String customer, String order, String amount) {
        return """
            {"customerId":"%s","merchantId":"mer-7","orderReference":"%s","amount":%s,"currency":"NGN","type":"PAY_IN_4"}
            """.formatted(customer, order, amount);
    }

    private JsonNode create(String key, String body, int status) throws Exception {
        var res = mvc.perform(post("/plans").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(status)).andReturn();
        return json.readTree(res.getResponse().getContentAsString());
    }

    @Test
    void checkout_creates_a_plan_and_a_retry_returns_the_same_plan() throws Exception {
        var key = UUID.randomUUID().toString();
        var first = create(key, body("cus-a", "ORD-100", "40000"), 201);
        assertThat(first.at("/schedule").size()).isEqualTo(4);
        assertThat(first.at("/merchantSettlement").decimalValue()).isEqualByComparingTo("38400.00");

        var retry = create(key, body("cus-a", "ORD-100", "40000"), 200);
        assertThat(retry.at("/id").asText()).isEqualTo(first.at("/id").asText());
        create(key, body("cus-a", "ORD-100", "41000"), 422); // same key, different request
    }

    @Test
    void customer_limit_is_enforced_across_active_plans() throws Exception {
        create(UUID.randomUUID().toString(), body("cus-b", "ORD-200", "240000"), 201);
        create(UUID.randomUUID().toString(), body("cus-b", "ORD-201", "240000"), 201);
        create(UUID.randomUUID().toString(), body("cus-b", "ORD-202", "30000"), 422);
    }

    @Test
    void payment_and_refund_flow_updates_the_schedule() throws Exception {
        var plan = create(UUID.randomUUID().toString(), body("cus-c", "ORD-300", "1000"), 201);
        var id = plan.at("/id").asText();
        mvc.perform(post("/plans/{id}/payments", id).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":250}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outstanding").value(750.00));
        mvc.perform(post("/plans/{id}/refunds", id).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":1000}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUNDED"))
                .andExpect(jsonPath("$.customerRefundDue").value(250.00));
        mvc.perform(get("/plans/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void invalid_requests_are_rejected() throws Exception {
        mvc.perform(post("/plans").contentType(MediaType.APPLICATION_JSON).content(body("cus-d", "ORD-400", "100")))
                .andExpect(status().isBadRequest());
        create(UUID.randomUUID().toString(), body("cus-d", "ORD-401", "0"), 400);
    }

    @Test
    @SuppressWarnings("unchecked")
    void relay_publishes_outbox_events_keyed_by_plan_and_stops_on_failure() throws Exception {
        var plan = create(UUID.randomUUID().toString(), body("cus-e", "ORD-500", "800"), 201);
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
        relay.publishPending();
        assertThat(outbox.findAll()).anyMatch(e -> e.getAggregateId().equals(plan.at("/id").asText()) && e.getPublishedAt() == null);

        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        relay.publishPending();
        assertThat(outbox.findAll()).allMatch(e -> e.getPublishedAt() != null);
        verify(kafka, atLeastOnce()).send(argThat((ProducerRecord<String, String> r) -> r.key().equals(plan.at("/id").asText())
                && r.headers().lastHeader("event-type") != null));
    }
}
