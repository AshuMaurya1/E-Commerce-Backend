package com.shopsphere.admin;

import java.util.List;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shopsphere.common.exception.BadRequestException;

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

        execute("DELETE FROM newsletter_subscribers WHERE email IN (SELECT email FROM users WHERE id IN (" + ids + "))");
        execute("UPDATE inventory_logs SET order_id = NULL WHERE order_id IN (SELECT id FROM orders WHERE user_id IN (" + ids + "))");
        execute("UPDATE inventory_logs SET actor_user_id = NULL WHERE actor_user_id IN (" + ids + ")");
        execute("UPDATE order_status_history SET changed_by_user_id = NULL WHERE changed_by_user_id IN (" + ids + ")");
        execute("DELETE FROM order_status_history WHERE order_id IN (SELECT id FROM orders WHERE user_id IN (" + ids + "))");
        execute("DELETE FROM order_items WHERE order_id IN (SELECT id FROM orders WHERE user_id IN (" + ids + "))");
        execute("DELETE FROM payments WHERE order_id IN (SELECT id FROM orders WHERE user_id IN (" + ids + "))");
        execute("DELETE FROM orders WHERE user_id IN (" + ids + ")");
        execute("DELETE FROM reviews WHERE user_id IN (" + ids + ")");
        execute("DELETE FROM wishlist_items WHERE user_id IN (" + ids + ")");
        execute("DELETE FROM cart_items WHERE cart_id IN (SELECT id FROM carts WHERE user_id IN (" + ids + "))");
        execute("DELETE FROM carts WHERE user_id IN (" + ids + ")");
        execute("DELETE FROM addresses WHERE user_id IN (" + ids + ")");
        execute("DELETE FROM refresh_tokens WHERE user_id IN (" + ids + ")");
        execute("DELETE FROM users WHERE id IN (" + ids + ")");

        return customerIds.size();
    }

    private int execute(String sql) {
        try {
            return entityManager.createNativeQuery(sql).executeUpdate();
        } catch (DataAccessException ex) {
            throw new BadRequestException("Customer cleanup failed: " + safeDatabaseMessage(ex));
        }
    }

    private String safeDatabaseMessage(DataAccessException ex) {
        String message = ex.getMostSpecificCause().getMessage();
        if (message == null || message.isBlank()) {
            return "database constraint prevented deletion";
        }
        int period = message.indexOf("\n");
        String singleLine = period >= 0 ? message.substring(0, period) : message;
        return singleLine.length() > 220 ? singleLine.substring(0, 220) : singleLine;
    }
}
