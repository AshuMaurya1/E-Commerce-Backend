package com.shopsphere.config;

import com.shopsphere.audit.AuditLogService;
import com.shopsphere.user.AccountStatus;
import com.shopsphere.user.Role;
import com.shopsphere.user.User;
import com.shopsphere.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Secure, idempotent SuperAdmin bootstrap.
 * Creates the initial SUPERADMIN only if none exists and SUPERADMIN_EMAIL / SUPERADMIN_PASSWORD are provided.
 * Never uses a hardcoded default password and never logs credentials.
 */
@Component
@Order(0)
public class SuperAdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SuperAdminBootstrap.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;

    @Value("${SUPERADMIN_EMAIL:}")
    private String superAdminEmail;

    @Value("${SUPERADMIN_PASSWORD:}")
    private String superAdminPassword;

    @Value("${SUPERADMIN_FULL_NAME:Platform SuperAdmin}")
    private String superAdminFullName;

    public SuperAdminBootstrap(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditLogService = auditLogService;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        bootstrapIfNeeded(superAdminEmail, superAdminPassword, superAdminFullName);
    }

    public boolean bootstrapIfNeeded(String email, String password, String fullName) {
        if (userRepository.countByRole(Role.SUPERADMIN) > 0) {
            return false;
        }

        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            log.warn("No SUPERADMIN account exists and SUPERADMIN_EMAIL/SUPERADMIN_PASSWORD are not configured.");
            return false;
        }

        String normalizedEmail = email.trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            log.warn("Cannot bootstrap SUPERADMIN: email {} is already registered to another account.", normalizedEmail);
            return false;
        }

        User superAdmin = new User();
        superAdmin.setFullName((fullName != null && !fullName.isBlank()) ? fullName.trim() : "Platform SuperAdmin");
        superAdmin.setEmail(normalizedEmail);
        superAdmin.setPasswordHash(passwordEncoder.encode(password));
        superAdmin.setRole(Role.SUPERADMIN);
        superAdmin.setStatus(AccountStatus.ACTIVE);

        User saved = userRepository.save(superAdmin);
        auditLogService.recordSuccess(
                null,
                "SUPERADMIN_BOOTSTRAPPED",
                saved.getId(),
                saved.getEmail(),
                "Initial SUPERADMIN account bootstrapped via environment configuration"
        );
        log.info("Initial SUPERADMIN account initialized for {}", normalizedEmail);
        return true;
    }
}
