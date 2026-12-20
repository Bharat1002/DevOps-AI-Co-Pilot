package com.copilot.auth;

import com.copilot.common.error.ApiException;
import com.copilot.workspace.WorkspaceService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    public record UserResponse(
            UUID id,
            String email,
            String displayName,
            String status,
            Instant createdAt
    ) {}

    public record MeResponse(
            UserResponse user,
            List<WorkspaceService.WorkspaceSummary> workspaces
    ) {}

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthCookieService cookieService;
    private final AuthProperties authProperties;
    private final WorkspaceService workspaceService;

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AuthCookieService cookieService,
            AuthProperties authProperties,
            WorkspaceService workspaceService
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.cookieService = cookieService;
        this.authProperties = authProperties;
        this.workspaceService = workspaceService;
    }

    public boolean isPublicRegistrationAllowed() {
        return authProperties.isPublicRegistrationAllowed();
    }

    @Transactional
    public UserResponse register(
            String email,
            String displayName,
            String password,
            HttpServletResponse response
    ) {
        if (!authProperties.isPublicRegistrationAllowed()) {
            throw ApiException.forbidden("Public account registration is disabled by administrator.");
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw ApiException.conflict("email-already-registered", "An account with this email already exists.");
        }

        String passwordHash = passwordEncoder.encode(password);
        UserEntity user = userRepository.save(new UserEntity(normalizedEmail, displayName.trim(), passwordHash));
        issueSession(user, UUID.randomUUID(), response);
        return toUserResponse(user);
    }

    @Transactional
    public UserResponse login(String email, String password, HttpServletResponse response) {
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        UserEntity user = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> ApiException.unauthorized("Invalid email or password."));

        if (!"ACTIVE".equals(user.getStatus()) || !passwordEncoder.matches(password, user.getPasswordHash())) {
            throw ApiException.unauthorized("Invalid email or password.");
        }

        issueSession(user, UUID.randomUUID(), response);
        return toUserResponse(user);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public UserResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        String rawToken = cookieService.readCookie(request, AuthCookieService.REFRESH_COOKIE_NAME)
                .orElseThrow(() -> ApiException.unauthorized("Refresh token cookie is missing."));

        String tokenHash = sha256Hex(rawToken);
        RefreshTokenEntity existing = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> {
                    cookieService.clearAuthCookies(response);
                    return ApiException.unauthorized("Invalid refresh token.");
                });

        Instant now = Instant.now();

        // Refresh token reuse detection (ADR-004): revoke the entire token family immediately!
        if (existing.isRevoked() || existing.getReplacedById() != null) {
            int revoked = refreshTokenRepository.revokeFamily(existing.getFamilyId(), now);
            cookieService.clearAuthCookies(response);
            log.warn("Refresh token reuse detected for userId={}, familyId={}, revokedCount={}",
                    existing.getUserId(), existing.getFamilyId(), revoked);
            throw ApiException.unauthorized("Refresh token reuse detected. Session revoked.");
        }

        if (existing.isExpired(now)) {
            existing.revoke(now, null);
            refreshTokenRepository.save(existing);
            cookieService.clearAuthCookies(response);
            throw ApiException.unauthorized("Refresh token expired.");
        }

        UserEntity user = userRepository.findById(existing.getUserId())
                .filter(u -> "ACTIVE".equals(u.getStatus()))
                .orElseThrow(() -> {
                    cookieService.clearAuthCookies(response);
                    return ApiException.unauthorized("User account is inactive.");
                });

        RefreshTokenEntity replacement = issueSession(user, existing.getFamilyId(), response);
        existing.revoke(now, replacement.getId());
        refreshTokenRepository.save(existing);

        return toUserResponse(user);
    }

    @Transactional
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        cookieService.readCookie(request, AuthCookieService.REFRESH_COOKIE_NAME)
                .map(this::sha256Hex)
                .flatMap(refreshTokenRepository::findByTokenHash)
                .ifPresent(token -> refreshTokenRepository.revokeFamily(token.getFamilyId(), Instant.now()));
        cookieService.clearAuthCookies(response);
    }

    @Transactional(readOnly = true)
    public MeResponse me(AuthenticatedUser authenticatedUser) {
        UserEntity user = userRepository.findById(authenticatedUser.userId())
                .orElseThrow(() -> ApiException.unauthorized("User account not found."));
        return new MeResponse(toUserResponse(user), workspaceService.listForUser(user.getId()));
    }

    private RefreshTokenEntity issueSession(UserEntity user, UUID familyId, HttpServletResponse response) {
        String rawRefreshToken = cookieService.generateRandomToken();
        String refreshHash = sha256Hex(rawRefreshToken);
        Instant expiresAt = Instant.now().plusSeconds(authProperties.refreshTokenTtlSeconds());
        RefreshTokenEntity tokenEntity = refreshTokenRepository.save(
                new RefreshTokenEntity(user.getId(), refreshHash, familyId, expiresAt)
        );
        String accessToken = jwtService.issueAccessToken(user);
        cookieService.setAuthCookies(response, accessToken, rawRefreshToken);
        return tokenEntity;
    }

    private UserResponse toUserResponse(UserEntity user) {
        return new UserResponse(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getStatus(),
                user.getCreatedAt()
        );
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
