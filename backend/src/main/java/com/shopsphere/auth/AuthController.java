package com.shopsphere.auth;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.shopsphere.auth.AuthService.AuthTokensResult;
import com.shopsphere.auth.dto.AuthDtos.AuthResponse;
import com.shopsphere.auth.dto.AuthDtos.LoginRequest;
import com.shopsphere.auth.dto.AuthDtos.RegisterRequest;
import com.shopsphere.auth.dto.AuthDtos.ResetPasswordRequest;
import com.shopsphere.common.ApiResponse;
import com.shopsphere.common.exception.ForbiddenException;
import com.shopsphere.config.AppProperties;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public static final String REFRESH_COOKIE_NAME = "shopsphere_refresh_token";

    private final AuthService authService;
    private final AppProperties appProperties;

    public AuthController(AuthService authService, AppProperties appProperties) {
        this.authService = authService;
        this.appProperties = appProperties;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<AuthResponse>> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletResponse response
    ) {
        AuthTokensResult result = authService.register(request);
        addRefreshCookie(response, result.rawRefreshToken(),
                Duration.ofMillis(appProperties.getJwt().getRefreshExpirationMs()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Account created successfully", result.response()));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletResponse response
    ) {
        AuthTokensResult result = authService.login(request);
        addRefreshCookie(response, result.rawRefreshToken(),
                Duration.ofMillis(appProperties.getJwt().getRefreshExpirationMs()));
        return ResponseEntity.ok(ApiResponse.ok("Signed in successfully", result.response()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(
            @CookieValue(name = REFRESH_COOKIE_NAME, required = false) String refreshToken,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        validateOriginIfPresent(request);
        // An anonymous visitor has no session to restore. Treat that as a normal
        // signed-out state instead of returning an expected-but-noisy 401.
        if (refreshToken == null || refreshToken.isBlank()) {
            return ResponseEntity.noContent().build();
        }
        AuthTokensResult result = authService.refresh(refreshToken);
        addRefreshCookie(response, result.rawRefreshToken(),
                Duration.ofMillis(appProperties.getJwt().getRefreshExpirationMs()));
        return ResponseEntity.ok(ApiResponse.ok("Session refreshed", result.response()));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(
            @CookieValue(name = REFRESH_COOKIE_NAME, required = false) String refreshToken,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        validateOriginIfPresent(request);
        Long userId = principal != null ? principal.getId() : null;
        authService.logout(refreshToken, userId);
        addRefreshCookie(response, "", Duration.ZERO);
        return ResponseEntity.ok(ApiResponse.ok("Logged out successfully", null));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse<Void>> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request
    ) {
        authService.resetPassword(request);
        return ResponseEntity.ok(ApiResponse.ok("If the account exists, the password has been reset", null));
    }

    private void addRefreshCookie(HttpServletResponse response, String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE_NAME, value)
                .httpOnly(true)
                .secure(appProperties.getCookie().isSecure())
                .sameSite(appProperties.getCookie().getSameSite())
                .path("/api/v1/auth")
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void validateOriginIfPresent(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || origin.isBlank()) {
            return;
        }

        String normalizedOrigin = origin.trim().replaceAll("/$", "");
        boolean configuredOrigin = Arrays.stream(appProperties.getCors().getAllowedOrigins().split(","))
                .map(String::trim)
                .map(value -> value.replaceAll("/$", ""))
                .anyMatch(normalizedOrigin::equalsIgnoreCase);

        boolean isVercelPreview;
        try {
            URI uri = URI.create(normalizedOrigin);
            String host = uri.getHost();
            isVercelPreview = "https".equalsIgnoreCase(uri.getScheme())
                    && host != null
                    && host.endsWith(".vercel.app")
                    && host.startsWith("e-commerce-side-");
        } catch (RuntimeException exception) {
            isVercelPreview = false;
        }

        if (!configuredOrigin && !isVercelPreview) {
            throw new ForbiddenException("Invalid request origin");
        }
    }
}
