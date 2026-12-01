package com.shopsphere.admin;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;

@Service
public class CustomerDataCleanupService {

    private final EntityManager entityManager;

    public CustomerDataCleanupService(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Transactional
    public long deleteAllCustomerData() {
        @SuppressWarnings("unchecked")
        List<Long> customerIds = entityManager.createNativeQuery(
                        "SELECT id FROM users WHERE role = 'CUSTOMER'")
                .getResultList()
                .stream()
                .map(id -> ((Number) id).longValue())
                .toList();

        if (customerIds.isEmpty()) {
            return 0;
        }

        String ids = customerIds.stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse("0");

        execute("DELETE ns FROM newsletter_subscribers ns JOIN users u ON u.email = ns.email WHERE u.role = 'CUSTOMER'");
        execute("UPDATE inventory_logs il JOIN orders o ON o.id = il.order_id JOIN users u ON u.id = o.user_id SET il.order_id = NULL WHERE u.role = 'CUSTOMER'");
        execute("UPDATE inventory_logs SET actor_user_id = NULL WHERE actor_user_id IN (" + ids + ")");
        execute("DELETE osh FROM order_status_history osh JOIN orders o ON o.id = osh.order_id WHERE o.user_id IN (" + ids + ")");
        execute("DELETE oi FROM order_items oi JOIN orders o ON o.id = oi.order_id WHERE o.user_id IN (" + ids + ")");
        execute("DELETE p FROM payments p JOIN orders o ON o.id = p.order_id WHERE o.user_id IN (" + ids + ")");
        execute("DELETE o FROM orders o WHERE o.user_id IN (" + ids + ")");
        execute("DELETE r FROM reviews r WHERE r.user_id IN (" + ids + ")");
        execute("DELETE w FROM wishlist_items w WHERE w.user_id IN (" + ids + ")");
        execute("DELETE ci FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.user_id IN (" + ids + ")");
        execute("DELETE c FROM carts c WHERE c.user_id IN (" + ids + ")");
        execute("DELETE a FROM addresses a WHERE a.user_id IN (" + ids + ")");
        execute("DELETE rt FROM refresh_tokens rt WHERE rt.user_id IN (" + ids + ")");
        execute("DELETE FROM users WHERE id IN (" + ids + ")");

        return customerIds.size();
    }

    private int execute(String sql) {
        return entityManager.createNativeQuery(sql).executeUpdate();
    }
}
