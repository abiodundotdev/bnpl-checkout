package io.github.abiodundotdev.bnpl.payments;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Published by the payment gateway when a customer's repayment (card, transfer, wallet) succeeds. */
public record PaymentReceived(String eventId, UUID planId, BigDecimal amount, String currency, Instant paidAt) {}
