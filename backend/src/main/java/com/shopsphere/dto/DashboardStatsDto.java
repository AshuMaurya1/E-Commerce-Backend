package com.shopsphere.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * DTO that holds aggregate shop statistics for the owner dashboard.
 * Add more fields here if you need additional metrics.
 */
public record DashboardStatsDto(
        long totalCustomers,
        long totalOrders,
        long pendingOrders,
        long completedOrders,
        long totalProducts,
        long outOfStockProducts,
        BigDecimal totalRevenue,
        LocalDateTime lastOrderDate
) {}
