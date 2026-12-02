package com.shopsphere.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.shopsphere.user.AccountStatus;
import com.shopsphere.user.Role;
import com.shopsphere.user.User;
import com.shopsphere.user.UserRepository;

@Component
@Profile("!prod")
@Order(1)
public class AdminSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminSeeder.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties appProperties;

    public AdminSeeder(UserRepository userRepository, PasswordEncoder passwordEncoder, AppProperties appProperties) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.appProperties = appProperties;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        synchronizeAdmin(
                appProperties.getSeed().getAdminEmail(),
                appProperties.getSeed().getAdminPassword(),
                "Primary Admin"
        );
        synchronizeAdmin(
                appProperties.getSeed().getAdminEmail2(),
                appProperties.getSeed().getAdminPassword2(),
                "Secondary Admin"
        );
    }

    private void synchronizeAdmin(String email, String password, String fullName) {
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            return;
        }

        String normalized = email.trim().toLowerCase();
        User admin = userRepository.findByEmailIgnoreCase(normalized).orElseGet(User::new);

        if (admin.getId() == null) {
            admin.setFullName(fullName);
        }
        admin.setEmail(normalized);
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.setRole(Role.ADMIN);
        admin.setStatus(AccountStatus.ACTIVE);
        userRepository.save(admin);

        log.info("Synchronized controlled administrator account: {}", normalized);
    }
}
