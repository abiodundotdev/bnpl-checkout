package io.github.abiodundotdev.bnpl.persistence;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface CustomerLockRepository extends JpaRepository<CustomerLock, String> {
    /** SELECT ... FOR UPDATE: other transactions for the same customer wait here until this one commits. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CustomerLock c where c.customerId = :customerId")
    Optional<CustomerLock> lock(String customerId);
}
