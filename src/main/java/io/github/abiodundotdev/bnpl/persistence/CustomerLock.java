package io.github.abiodundotdev.bnpl.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One row per customer, used only as a lock. Checking the spending limit and creating a plan must not interleave
 * for the same customer, or two parallel checkouts could each see room under the limit and together exceed it.
 */
@Entity
@Table(name = "customer_locks")
public class CustomerLock {
    @Id
    private String customerId;

    protected CustomerLock() {}

    public CustomerLock(String customerId) { this.customerId = customerId; }
}
