package io.github.abiodundotdev.bnpl.payments;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.github.abiodundotdev.bnpl.api.PlanService;
import io.github.abiodundotdev.bnpl.domain.PlanRuleException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Transient failures, including optimistic-lock conflicts when a refund and a payment hit the same plan at once,
 * are retried with exponential back-off. Poison messages and business-rule failures go straight to "<topic>.DLT".
 */
@Configuration
public class KafkaErrorHandling {
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template) {
        var backOff = new ExponentialBackOff(200, 2.0);
        backOff.setMaxElapsedTime(15_000);
        var handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(template), backOff);
        handler.addNotRetryableExceptions(JsonProcessingException.class, PaymentsConsumer.InvalidPaymentException.class,
                PlanRuleException.class, PlanService.PlanNotFoundException.class);
        return handler;
    }
}
