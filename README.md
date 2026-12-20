# bnpl-checkout

A **Buy Now Pay Later** microservice in Java 21 and Spring Boot 3. A merchant's checkout calls it to turn an order into an instalment plan. It checks the customer's spending limit, builds the schedule, works out the merchant's settlement, takes repayments, handles refunds from returned goods, and publishes every change to **Kafka** through a transactional outbox.

## Products

| Plan | Instalments | Price to the customer |
|---|---|---|
| `PAY_IN_4` | 4, the first at checkout, then every two weeks | interest-free |
| `MONTHLY_3` | 3 monthly | flat fee of 1.5% of the order per month |
| `MONTHLY_6` | 6 monthly | flat fee of 1.5% of the order per month |

The merchant is settled the order amount less a **merchant discount rate** (4% by default), which is how interest-free BNPL is paid for.

## Flow

```mermaid
sequenceDiagram
    participant M as Merchant checkout
    participant S as bnpl-checkout
    participant DB as PostgreSQL
    participant R as OutboxRelay
    participant K as Kafka (bnpl.plan-events)

    M->>S: POST /plans (Idempotency-Key)
    S->>DB: key seen? return the first plan
    S->>DB: customer's open balance (spending limit check)
    S->>DB: one transaction: plan + schedule + idempotency key + outbox event
    S-->>M: 201 plan with schedule and merchant settlement
    loop every second
        R->>DB: unpublished events, oldest first
        R->>K: send (key = plan id, header event-id)
        R->>DB: mark published
    end
```

## Money rules

- **Exact schedules.** The total is split into equal instalments, rounded down to the cent, and the leftover cents go on the first instalment, so the schedule always adds up to the total. All money is `BigDecimal` at 2 decimal places; no floating point.
- **Oldest first.** A payment clears the oldest unpaid instalment first. Any overpayment is returned to the caller rather than kept.
- **Refunds cut from the end.** A partial refund (one item returned) reduces the *last* instalments first, so the customer's next payments stay as agreed. If the refund is larger than what is still unpaid, the difference is owed back to the customer, because they already paid it.
- **Full refunds waive the fee.** Returning the whole order cancels everything unpaid, waives the plan fee, and records everything already paid (fee included) as owed back to the customer.
- **Spending limit.** A new plan is declined if the customer's unpaid balance across active plans plus this order would pass their limit, or if the order is above the product maximum.

## Design decisions

**Idempotent checkout.** `POST /plans` requires an `Idempotency-Key`. The key is stored with a SHA-256 hash of the request, in the same transaction as the plan. A retry with the same body returns the original plan (`200`). The same key with a different body is rejected (`422`), so a client bug cannot silently create a different plan. The database also enforces one plan per merchant order (`unique (merchant_id, order_reference)`).

**Transactional outbox.** Every change writes its event (`PlanCreated`, `PaymentApplied`, `PlanCompleted`, `PlanRefunded`) to `outbox_events` in the same transaction. `OutboxWriter` uses `Propagation.MANDATORY`, so it is impossible to write an event outside the business transaction. `OutboxRelay` publishes on a schedule:
- the Kafka key is the **plan id**, so all events of one plan go to one partition and are consumed in order;
- the producer runs with `acks=all` and idempotence enabled;
- an `event-id` header lets consumers de-duplicate, because delivery is at-least-once;
- a failed send **stops the batch**, so a later event of the same plan is never published ahead of an earlier one.

**Optimistic locking.** `Plan` carries a JPA `@Version`. Two concurrent changes to one plan (a payment and a refund at the same moment) cannot overwrite each other: the second gets `409 Conflict` and retries.

**Schema owned by Flyway.** Tables, unique constraints and indexes live in `V1__init.sql`; Hibernate only validates the schema (`ddl-auto: validate`).

**Errors as problem details.** Rule violations return `422`, missing plans `404`, conflicts `409`, invalid input `400`, all as RFC 7807 `ProblemDetail`.

**Operations.** Actuator health with Kubernetes liveness and readiness probes, Prometheus metrics (`bnpl.plans.created` by plan type, `bnpl.plans.declined` by reason, `bnpl.outbox.published`, `bnpl.outbox.failures`), and an OpenAPI UI at `/swagger-ui.html`.

## API

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/plans` | Create a plan at checkout (header `Idempotency-Key`) |
| `GET` | `/plans/{id}` | Plan, schedule, balance and refund state |
| `POST` | `/plans/{id}/payments` | Apply a repayment |
| `POST` | `/plans/{id}/refunds` | Apply a merchant refund (partial or full) |

```bash
curl -X POST localhost:8080/plans -H 'Content-Type: application/json' -H 'Idempotency-Key: 5f2c9a' \
  -d '{"customerId":"cus-42","merchantId":"mer-7","orderReference":"ORD-1009","amount":40000,"currency":"NGN","type":"PAY_IN_4"}'
```


## Kafka

| Topic | Direction | Key | Events |
|---|---|---|---|
| `bnpl.plan-events` | produced (outbox) | plan id | `PlanCreated`, `PaymentApplied`, `PlanCompleted`, `PlanRefunded` |
| `payments.received` | consumed | plan id | repayments from the payment gateway |
| `payments.received.DLT` | produced on failure | plan id | messages that could not be processed |

**Consumer guarantees.** `PaymentsConsumer` writes an inbox row (`processed_events`) in the same transaction as the payment, so a redelivered message is skipped. Offsets are committed per record after the transaction. Optimistic-lock conflicts (a refund and a payment landing on one plan at once) are retried with exponential back-off; unreadable messages and business-rule failures go straight to the dead-letter topic.

## Concurrency control

| Race | Protection |
|---|---|
| Two checkouts for one customer both see room under the limit | **Mutual exclusion per customer:** a `SELECT ... FOR UPDATE` row lock on `customer_locks` makes the limit check and the insert one critical section. The lock row is created before the transaction opens, so a request never holds two pool connections. |
| A payment and a refund change the same plan at once | **Optimistic locking** (`@Version`): the second write fails and is retried (consumer) or returns `409` (API). |
| A retried checkout | Idempotency key table with a unique primary key. |
| The same order submitted twice | `unique (merchant_id, order_reference)`. |
| A redelivered Kafka message | Inbox table keyed by event id. |
| Events published out of order | Outbox relay publishes in id order, keyed by plan id, and stops the batch on the first failure. |

`ConcurrencyAndConsumerTest` fires 12 parallel checkouts of 60,000 at a customer with a 500,000 limit and asserts that exactly 8 succeed.

## Observability

| Signal | How |
|---|---|
| Traces | OpenTelemetry, exported over OTLP to the collector and on to Jaeger. Micrometer Tracing bridges Spring to OpenTelemetry, and Spring Kafka observation puts the trace context in Kafka headers, so one trace follows a request from HTTP through the outbox to the consumer. |
| Metrics | Micrometer: HTTP latency histograms, JVM, connection pool, Kafka client and the business counters listed above, scraped by Prometheus at `/actuator/prometheus`. |
| Logs | Structured JSON (Elastic Common Schema) with `traceId` and `spanId` on every line. |
| Health | Actuator liveness and readiness groups, used by the Kubernetes probes. |

## Production readiness

- **Graceful shutdown:** in-flight requests and messages finish before the process stops; consumers commit and leave the group cleanly.
- **Containers:** multi-stage Dockerfile, non-root user, read-only root filesystem, all Linux capabilities dropped.
- **Kubernetes:** Deployment with liveness and readiness probes, resource requests and limits, a PodDisruptionBudget, and a HorizontalPodAutoscaler (`deploy/k8s`).
- **Configuration:** everything environment-specific comes from environment variables or a Secret; nothing sensitive is committed.
- **Database migrations:** Flyway, versioned SQL in `src/main/resources/db/migration`; Hibernate only validates.
- **CI:** build and test on every push and pull request, Docker image build, CodeQL code scanning, and Dependabot for dependency, Action and base-image updates.
- **Repository hygiene:** `SECURITY.md`, `CHANGELOG.md`, `Makefile`, `.editorconfig`, `.dockerignore`, MIT licence.

## Run it

```bash
make up        # or: docker compose up --build
```

| Service | Address |
|---|---|
| This service | http://localhost:8080 (OpenAPI UI at `/swagger-ui.html`) |
| Kafka (from the host) | localhost:9094 |
| Kafka UI | http://localhost:8090 |
| Jaeger (traces) | http://localhost:16686 |
| Prometheus (metrics) | http://localhost:9090 |

Compose also starts PostgreSQL where the service needs it, creates the Kafka topics with 6 partitions each, and runs an OpenTelemetry collector.

```bash
./gradlew build   # compile and run all tests
```

## Tests

- **Domain (`PlanTest`):** exact splits with leftover cents, monthly fees, oldest-first payments and overpayments, partial refunds from the end, refunds above the unpaid balance, full refunds that waive the fee.
- **Concurrency and consumer (`ConcurrencyAndConsumerTest`):** 12 parallel checkouts against one limit, payment events applied once when redelivered, malformed events rejected.
- **API (`PlanApiTest`, Spring Boot test with H2 in PostgreSQL mode and the real Flyway migration):** idempotent checkout and key reuse with a different body, spending limit across plans, payment and refund flow, validation errors, and the outbox relay keying by plan id and stopping on a broker failure.

## Layout

```
src/main/java/.../domain       Plan, Instalment, PlanType, money rules
src/main/java/.../api          controller, service, DTOs, problem-detail mapping
src/main/java/.../outbox       outbox entity, writer and Kafka relay
src/main/java/.../persistence  repositories, idempotency keys
src/main/resources/db/migration  Flyway migrations
deploy/k8s                     Deployment, Service, HorizontalPodAutoscaler
```

## Licence

MIT
