package com.shopsphere.repository;

import com.shopsphere.model.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.math.BigDecimal;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {
    long countByStatus(String status);

    @Query("SELECT SUM(o.paidAmount) FROM Order o")
    Optional<BigDecimal> sumPaidAmount();

    Optional<Order> findTopByOrderByCreatedAtDesc();
}
