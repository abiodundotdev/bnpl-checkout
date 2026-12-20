package io.github.abiodundotdev.bnpl.persistence;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class CustomerLocks {
    private final CustomerLockRepository repository;

    public CustomerLocks(CustomerLockRepository repository) { this.repository = repository; }

    /**
     * Creates the customer's lock row if it does not exist yet. Called before the business transaction opens, so it
     * never needs a second database connection while the first is held (which could exhaust the pool under load).
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void ensureExists(String customerId) {
        if (repository.existsById(customerId)) return;
        try {
            repository.saveAndFlush(new CustomerLock(customerId));
        } catch (DataIntegrityViolationException alreadyCreated) {
            // a parallel request created it first: fine
        }
    }

    /** Takes the row lock inside the caller's transaction; it is released when that transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void acquire(String customerId) {
        repository.lock(customerId).orElseThrow(() -> new IllegalStateException("Lock row missing for " + customerId));
    }
}
