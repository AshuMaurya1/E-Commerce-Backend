package com.shopsphere.superadmin.dto;

import com.shopsphere.user.AccountStatus;
import com.shopsphere.user.Role;
import com.shopsphere.user.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public final class SuperAdminDtos {

    private SuperAdminDtos() {}

    public record CreateAdminRequest(
            @NotBlank(message = "Full name is required")
            @Size(min = 2, max = 120, message = "Full name must be between 2 and 120 characters")
            String fullName,

            @NotBlank(message = "Email is required")
            @Email(message = "Please enter a valid email address")
            @Size(max = 180)
            String email,

            @NotBlank(message = "Initial password is required")
            @Size(min = 8, max = 100, message = "Password must be at least 8 characters")
            @Pattern(
                    regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).+$",
                    message = "Password must include uppercase, lowercase, and a number"
            )
            String password,

            @Pattern(regexp = "^$|^[0-9+\\-\\s]{7,20}$", message = "Phone number format is invalid")
            String phone
    ) {}

    public record UpdateAdminStatusRequest(
            @NotNull(message = "Status is required")
            AccountStatus status,

            @Size(max = 300)
            String reason
    ) {}

    public record ResetAdminPasswordRequest(
            @NotBlank(message = "New password is required")
            @Size(min = 8, max = 100, message = "Password must be at least 8 characters")
            @Pattern(
                    regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).+$",
                    message = "Password must include uppercase, lowercase, and a number"
            )
            String newPassword
    ) {}

    public record AdminAccountResponse(
            Long id,
            String fullName,
            String email,
            String phone,
            Role role,
            AccountStatus status,
            boolean active,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static AdminAccountResponse from(User user) {
            return new AdminAccountResponse(
                    user.getId(),
                    user.getFullName(),
                    user.getEmail(),
                    user.getPhone(),
                    user.getRole(),
                    user.getStatus(),
                    user.isActive(),
                    user.getCreatedAt(),
                    user.getUpdatedAt()
            );
        }
    }
}
