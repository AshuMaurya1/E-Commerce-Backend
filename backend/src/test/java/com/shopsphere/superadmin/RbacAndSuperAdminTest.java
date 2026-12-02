package com.shopsphere.superadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopsphere.audit.AuditLogRepository;
import com.shopsphere.auth.dto.AuthDtos.LoginRequest;
import com.shopsphere.config.SuperAdminBootstrap;
import com.shopsphere.superadmin.dto.SuperAdminDtos.CreateAdminRequest;
import com.shopsphere.superadmin.dto.SuperAdminDtos.ResetAdminPasswordRequest;
import com.shopsphere.superadmin.dto.SuperAdminDtos.UpdateAdminStatusRequest;
import com.shopsphere.user.AccountStatus;
import com.shopsphere.user.Role;
import com.shopsphere.user.User;
import com.shopsphere.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RbacAndSuperAdminTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private SuperAdminBootstrap superAdminBootstrap;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void publicSignupIgnoresRoleEscalationAndAssignsCustomer() throws Exception {
        String payload = """
                {
                  "fullName": "Escalation Tester",
                  "email": "escalate.test@shopsphere.local",
                  "password": "Password123",
                  "role": "SUPERADMIN"
                }
                """;

        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.role").value("CUSTOMER"))
                .andReturn();

        String customerToken = objectMapper.readTree(reg.getResponse().getContentAsString())
                .path("data").path("accessToken").asText();

        // Customer rejected from Admin & SuperAdmin APIs
        mockMvc.perform(get("/api/v1/admin/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/superadmin/admins")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/superadmin/admins")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateAdminRequest("Rogue Admin", "rogue@shopsphere.local", "Password123", null))))
                .andExpect(status().isForbidden());
    }

    @Test
    void superAdminBootstrapIsIdempotentAndAdminLifecycleWorksWithImmediateTokenInvalidation() throws Exception {
        String saEmail = "superadmin.test@shopsphere.local";
        String saPass = "SuperAdmin@123";

        // First bootstrap creates SUPERADMIN (if none exists yet in test context)
        if (userRepository.countByRole(Role.SUPERADMIN) == 0) {
            boolean created = superAdminBootstrap.bootstrapIfNeeded(saEmail, saPass, "Test SuperAdmin");
            assertThat(created).isTrue();
        }
        // Second call must be idempotent and never create duplicates
        boolean second = superAdminBootstrap.bootstrapIfNeeded("another.sa@shopsphere.local", saPass, "Dup");
        assertThat(second).isFalse();
        assertThat(userRepository.countByRole(Role.SUPERADMIN)).isEqualTo(1L);

        User sa = userRepository.findByEmailIgnoreCase(saEmail).orElseGet(() ->
                userRepository.findAll().stream().filter(u -> u.getRole() == Role.SUPERADMIN).findFirst().orElseThrow()
        );
        sa.setPasswordHash(passwordEncoder.encode(saPass));
        userRepository.save(sa);

        // SuperAdmin login
        String saToken = loginAndGetToken(sa.getEmail(), saPass);

        // SuperAdmin creates an Admin
        MvcResult createRes = mockMvc.perform(post("/api/v1/superadmin/admins")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + saToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateAdminRequest("Store Ops Admin", "ops.admin@shopsphere.local", "OpsAdmin@123", "9876543210"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.role").value("ADMIN"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andReturn();

        long adminId = objectMapper.readTree(createRes.getResponse().getContentAsString())
                .path("data").path("id").asLong();

        // Duplicate email rejected
        mockMvc.perform(post("/api/v1/superadmin/admins")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + saToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateAdminRequest("Dup Admin", "ops.admin@shopsphere.local", "OpsAdmin@123", null))))
                .andExpect(status().isConflict());

        // New Admin logs in
        String adminToken = loginAndGetToken("ops.admin@shopsphere.local", "OpsAdmin@123");

        // Admin can access /api/v1/admin/dashboard
        mockMvc.perform(get("/api/v1/admin/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk());

        // Admin CANNOT access /api/v1/superadmin/** or create another Admin
        mockMvc.perform(get("/api/v1/superadmin/admins")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/superadmin/admins")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateAdminRequest("Nested Admin", "nested@shopsphere.local", "Password123", null))))
                .andExpect(status().isForbidden());

        // Admin CANNOT modify SuperAdmin via /api/v1/admin/customers/{id}/status (IDOR / privilege escalation)
        mockMvc.perform(patch("/api/v1/admin/customers/" + sa.getId() + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isBadRequest());

        // SuperAdmin suspends the Admin
        mockMvc.perform(patch("/api/v1/superadmin/admins/" + adminId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + saToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new UpdateAdminStatusRequest(AccountStatus.SUSPENDED, "Policy audit"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.data.active").value(false));

        // Existing Admin JWT token MUST be rejected immediately
        mockMvc.perform(get("/api/v1/admin/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnauthorized());

        // Suspended Admin login MUST be rejected
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("ops.admin@shopsphere.local", "OpsAdmin@123"))))
                .andExpect(status().isForbidden());

        // SuperAdmin reactivates Admin
        mockMvc.perform(patch("/api/v1/superadmin/admins/" + adminId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + saToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new UpdateAdminStatusRequest(AccountStatus.ACTIVE, "Cleared"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        // SuperAdmin resets Admin password and invalidates old sessions
        String reactivatedToken = loginAndGetToken("ops.admin@shopsphere.local", "OpsAdmin@123");
        mockMvc.perform(put("/api/v1/superadmin/admins/" + adminId + "/reset-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + saToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ResetAdminPasswordRequest("NewOpsPass@99"))))
                .andExpect(status().isOk());

        // Old token rejected after password reset
        mockMvc.perform(get("/api/v1/admin/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + reactivatedToken))
                .andExpect(status().isUnauthorized());

        // New password works
        loginAndGetToken("ops.admin@shopsphere.local", "NewOpsPass@99");

        // Audit logs recorded and contain no password secrets
        MvcResult auditRes = mockMvc.perform(get("/api/v1/superadmin/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + saToken))
                .andExpect(status().isOk())
                .andReturn();
        String auditBody = auditRes.getResponse().getContentAsString();
        assertThat(auditBody).contains("ADMIN_CREATED", "ADMIN_SUSPENDED", "ADMIN_ACTIVATED", "ADMIN_PASSWORD_RESET");
        assertThat(auditBody).doesNotContain("NewOpsPass@99");
        assertThat(auditBody).doesNotContain("OpsAdmin@123");
    }

    @Test
    void invalidJwtTokenIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized());
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, password))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        return json.path("data").path("accessToken").asText();
    }
}
