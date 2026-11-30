package com.shopsphere.service;

import com.shopsphere.dto.DashboardStatsDto;
import com.shopsphere.order.OrderRepository;
import com.shopsphere.order.OrderStatus;
import com.shopsphere.product.ProductRepository;
import com.shopsphere.user.Role;
import com.shopsphere.user.UserRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.data.domain.PageRequest;

@Service
public class DashboardService {

    private final OrderRepository orderRepo;
    private final UserRepository userRepo;
    private final ProductRepository productRepo;

    public DashboardService(OrderRepository orderRepo,
                            UserRepository userRepo,
                            ProductRepository productRepo) {
        this.orderRepo = orderRepo;
        this.userRepo = userRepo;
        this.productRepo = productRepo;
    }

    public DashboardStatsDto getStats() {
        long totalCustomers = userRepo.countByRole(Role.CUSTOMER);
        long totalOrders = orderRepo.count();
        long pendingOrders = orderRepo.countByStatusIn(List.of(
                OrderStatus.PENDING_PAYMENT, OrderStatus.PLACED, OrderStatus.CONFIRMED, OrderStatus.PACKED));
        long completedOrders = orderRepo.countByStatusIn(List.of(OrderStatus.DELIVERED));
        long totalProducts = productRepo.count();
        long outOfStockProducts = productRepo.countByStockQuantityLessThanEqual(0);
        BigDecimal totalRevenue = orderRepo.calculateTotalRevenue();
        LocalDateTime lastOrderDate = orderRepo.findTopRecentOrders(PageRequest.of(0, 1))
                .stream().findFirst()
                .map(o -> LocalDateTime.ofInstant(o.getCreatedAt(), ZoneOffset.UTC))
                .orElse(null);

        return new DashboardStatsDto(
                totalCustomers,
                totalOrders,
                pendingOrders,
                completedOrders,
                totalProducts,
                outOfStockProducts,
                totalRevenue,
                lastOrderDate
        );
    }
}
