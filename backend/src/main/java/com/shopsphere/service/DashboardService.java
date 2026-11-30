package com.shopsphere.service;

import com.shopsphere.dto.DashboardStatsDto;
import com.shopsphere.repository.OrderRepository;
import com.shopsphere.repository.ProductRepository;
import com.shopsphere.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;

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
        long totalCustomers = userRepo.countByRole("CUSTOMER");
        long totalOrders = orderRepo.count();
        long pendingOrders = orderRepo.countByStatus("PENDING");
        long completedOrders = orderRepo.countByStatus("COMPLETED");
        long totalProducts = productRepo.count();
        long outOfStockProducts = productRepo.countByStockQuantityLessThanEqual(0);
        BigDecimal totalRevenue = orderRepo.sumPaidAmount().orElse(BigDecimal.ZERO);
        LocalDateTime lastOrderDate = orderRepo.findTopByOrderByCreatedAtDesc()
                .map(o -> o.getCreatedAt())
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
