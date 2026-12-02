package com.shopsphere.superadmin;

import com.shopsphere.audit.AuditLogService;
import com.shopsphere.auth.RefreshTokenRepository;
import com.shopsphere.auth.UserPrincipal;
import com.shopsphere.common.PagedResponse;
import com.shopsphere.common.exception.BadRequestException;
import com.shopsphere.common.exception.ConflictException;
import com.shopsphere.common.exception.ForbiddenException;
import com.shopsphere.common.exception.ResourceNotFoundException;
import com.shopsphere.superadmin.dto.SuperAdminDtos.AdminAccountResponse;
import com.shopsphere.superadmin.dto.SuperAdminDtos.CreateAdminRequest;
import com.shopsphere.superadmin.dto.SuperAdminDtos.ResetAdminPasswordRequest;
import com.shopsphere.superadmin.dto.SuperAdminDtos.UpdateAdminStatusRequest;
import com.shopsphere.user.AccountStatus;
import com.shopsphere.user.Role;
import com.shopsphere.user.User;
import com.shopsphere.user.UserRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SuperAdminService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;

    public SuperAdminService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public AdminAccountResponse createAdmin(UserPrincipal actor, CreateAdminRequest request) {
        requireSuperAdmin(actor, "ADMIN_CREATED", null, request.email());

        String normalizedEmail = request.email().trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            auditLogService.recordFailure(
                    actor,
                    "ADMIN_CREATED",
                    null,
                    normalizedEmail,
                    "Duplicate email rejected during admin creation"
            );
            throw new ConflictException("An account with this email already exists");
        }

        User admin = new User();
        admin.setFullName(request.fullName().trim());
        admin.setEmail(normalizedEmail);
        admin.setPasswordHash(passwordEncoder.encode(request.password()));
        admin.setPhone(request.phone() == null || request.phone().isBlank() ? null : request.phone().trim());
        admin.setRole(Role.ADMIN);
        admin.setStatus(AccountStatus.ACTIVE);

        User saved = userRepository.save(admin);
        auditLogService.recordSuccess(
                actor,
                "ADMIN_CREATED",
                saved.getId(),
                saved.getEmail(),
                "Admin account created by SuperAdmin"
        );
        return AdminAccountResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public PagedResponse<AdminAccountResponse> listAdmins(String search, Pageable pageable) {
        return PagedResponse.from(
                userRepository.searchByRole(Role.ADMIN, search, pageable).map(AdminAccountResponse::from)
        );
    }

    @Transactional(readOnly = true)
    public AdminAccountResponse getAdmin(Long id) {
        User admin = findAdminOrThrow(id);
        return AdminAccountResponse.from(admin);
    }

    @Transactional
    public AdminAccountResponse updateAdminStatus(
            UserPrincipal actor,
            Long id,
            UpdateAdminStatusRequest request
    ) {
        requireSuperAdmin(actor, "ADMIN_STATUS_UPDATE", id, null);
        User admin = findAdminOrThrow(id);

        if (actor != null && actor.getId().equals(admin.getId())) {
            auditLogService.recordFailure(
                    actor,
                    "ADMIN_STATUS_UPDATE",
                    admin.getId(),
                    admin.getEmail(),
                    "Attempted to modify own status"
            );
            throw new BadRequestException("Cannot change your own account status");
        }

        AccountStatus previousStatus = admin.getStatus();
        AccountStatus nextStatus = request.status();
        admin.setStatus(nextStatus);

        if (nextStatus != AccountStatus.ACTIVE) {
            admin.incrementTokenVersion();
            refreshTokenRepository.revokeAllActiveByUserId(admin.getId());
        }

        User saved = userRepository.save(admin);

        String actionType = switch (nextStatus) {
            case ACTIVE -> "ADMIN_ACTIVATED";
            case SUSPENDED -> "ADMIN_SUSPENDED";
            case INACTIVE -> "ADMIN_DEACTIVATED";
        };
        String reason = request.reason() != null && !request.reason().isBlank()
                ? request.reason().trim()
                : "Status changed from " + previousStatus + " to " + nextStatus;

        auditLogService.recordSuccess(actor, actionType, saved.getId(), saved.getEmail(), reason);
        return AdminAccountResponse.from(saved);
    }

    @Transactional
    public void resetAdminPassword(
            UserPrincipal actor,
            Long id,
            ResetAdminPasswordRequest request
    ) {
        requireSuperAdmin(actor, "ADMIN_PASSWORD_RESET", id, null);
        User admin = findAdminOrThrow(id);

        admin.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        admin.incrementTokenVersion();
        refreshTokenRepository.revokeAllActiveByUserId(admin.getId());
        userRepository.save(admin);

        auditLogService.recordSuccess(
                actor,
                "ADMIN_PASSWORD_RESET",
                admin.getId(),
                admin.getEmail(),
                "Admin password reset and active sessions invalidated"
        );
    }

    private User findAdminOrThrow(Long id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Admin account not found"));
        if (user.getRole() != Role.ADMIN) {
            throw new BadRequestException("Target user is not an ADMIN account");
        }
        return user;
    }

    private void requireSuperAdmin(UserPrincipal actor, String action, Long targetId, String targetEmail) {
        if (actor == null || actor.getRole() != Role.SUPERADMIN) {
            auditLogService.recordFailure(
                    actor,
                    action,
                    targetId,
                    targetEmail,
                    "Unauthorized privileged operation attempt"
            );
            throw new ForbiddenException("Only SUPERADMIN is authorized for this operation");
        }
    }
}
