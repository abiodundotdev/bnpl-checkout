package io.github.abiodundotdev.bnpl.persistence;

import io.github.abiodundotdev.bnpl.domain.Plan;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PlanRepository extends JpaRepository<Plan, UUID> {

    /** Unpaid balance across the customer's active plans: their current exposure. */
    @Query("select coalesce(sum(i.amount - i.paid), 0) from Instalment i join i.plan p where p.customerId = :customerId and p.status = 'ACTIVE'")
    BigDecimal outstandingForCustomer(String customerId);
}
