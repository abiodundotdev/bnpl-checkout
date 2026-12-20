package io.github.abiodundotdev.bnpl.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Remembers each Idempotency-Key with a hash of its request, so a retry returns the first result. */
@Entity
@Table(name = "idempotency_keys")
public class IdempotencyRecord {
    @Id
    @Column(name = "idempotency_key")
    private String key;
    private String requestHash;
    private UUID planId;
    private Instant createdAt;

    protected IdempotencyRecord() {}

    public IdempotencyRecord(String key, String requestHash, UUID planId, Instant createdAt) {
        this.key = key;
        this.requestHash = requestHash;
        this.planId = planId;
        this.createdAt = createdAt;
    }

    public String getRequestHash() { return requestHash; }
    public UUID getPlanId() { return planId; }
}
