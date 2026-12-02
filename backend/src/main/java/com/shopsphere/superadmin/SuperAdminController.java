package com.shopsphere.superadmin;

import com.shopsphere.audit.AuditLog;
import com.shopsphere.audit.AuditLogService;
import com.shopsphere.auth.UserPrincipal;
import com.shopsphere.common.ApiResponse;
import com.shopsphere.common.PagedResponse;
import com.shopsphere.superadmin.dto.SuperAdminDtos.AdminAccountResponse;
import com.shopsphere.superadmin.dto.SuperAdminDtos.CreateAdminRequest;
import com.shopsphere.superadmin.dto.SuperAdminDtos.ResetAdminPasswordRequest;
import com.shopsphere.superadmin.dto.SuperAdminDtos.UpdateAdminStatusRequest;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/superadmin")
@PreAuthorize("hasRole('SUPERADMIN')")
public class SuperAdminController {

    private final SuperAdminService superAdminService;
    private final AuditLogService auditLogService;

    public SuperAdminController(SuperAdminService superAdminService, AuditLogService auditLogService) {
        this.superAdminService = superAdminService;
        this.auditLogService = auditLogService;
    }

    @PostMapping("/admins")
    public ResponseEntity<ApiResponse<AdminAccountResponse>> createAdmin(
            @AuthenticationPrincipal UserPrincipal actor,
            @Valid @RequestBody CreateAdminRequest request
    ) {
        AdminAccountResponse created = superAdminService.createAdmin(actor, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Admin account created", created));
    }

    @GetMapping("/admins")
    public ResponseEntity<ApiResponse<PagedResponse<AdminAccountResponse>>> listAdmins(
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                superAdminService.listAdmins(
                        search,
                        PageRequest.of(Math.max(page, 0), Math.min(size, 100), Sort.by(Sort.Direction.DESC, "createdAt"))
                )
        ));
    }

    @GetMapping("/admins/{id}")
    public ResponseEntity<ApiResponse<AdminAccountResponse>> getAdmin(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(superAdminService.getAdmin(id)));
    }

    @PatchMapping("/admins/{id}/status")
    public ResponseEntity<ApiResponse<AdminAccountResponse>> updateAdminStatus(
            @AuthenticationPrincipal UserPrincipal actor,
            @PathVariable Long id,
            @Valid @RequestBody UpdateAdminStatusRequest request
    ) {
        AdminAccountResponse updated = superAdminService.updateAdminStatus(actor, id, request);
        return ResponseEntity.ok(ApiResponse.ok("Admin account status updated", updated));
    }

    @PutMapping("/admins/{id}/reset-password")
    public ResponseEntity<ApiResponse<Void>> resetAdminPassword(
            @AuthenticationPrincipal UserPrincipal actor,
            @PathVariable Long id,
            @Valid @RequestBody ResetAdminPasswordRequest request
    ) {
        superAdminService.resetAdminPassword(actor, id, request);
        return ResponseEntity.ok(ApiResponse.ok("Admin password reset successfully", null));
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<ApiResponse<PagedResponse<AuditLog>>> listAuditLogs(
            @RequestParam(required = false) String actionType,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                auditLogService.listLogs(
                        actionType,
                        PageRequest.of(Math.max(page, 0), Math.min(size, 100))
                )
        ));
    }
}
