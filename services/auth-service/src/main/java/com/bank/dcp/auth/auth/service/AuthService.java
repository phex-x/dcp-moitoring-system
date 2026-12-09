package com.bank.dcp.auth.auth.service;

import com.bank.dcp.auth.audit.service.AuthAuditService;
import com.bank.dcp.auth.auth.dto.LoginRequest;
import com.bank.dcp.auth.auth.dto.RegisterRequest;
import com.bank.dcp.auth.auth.dto.TokenResponse;
import com.bank.dcp.auth.auth.dto.TokenUserResponse;
import com.bank.dcp.auth.common.AuthException;
import com.bank.dcp.auth.refresh.entity.RefreshTokenEntity;
import com.bank.dcp.auth.refresh.repository.RefreshTokenRepository;
import com.bank.dcp.auth.refresh.service.RefreshTokenService;
import com.bank.dcp.auth.role.entity.RoleEntity;
import com.bank.dcp.auth.role.entity.UserRoleEntity;
import com.bank.dcp.auth.role.repository.RoleRepository;
import com.bank.dcp.auth.security.AuthTokenService;
import com.bank.dcp.auth.user.dto.UserResponse;
import com.bank.dcp.auth.user.entity.UserEntity;
import com.bank.dcp.auth.user.repository.UserRepository;
import com.bank.dcp.auth.user.service.AuthUserMapper;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private static final String ACTIVE = "ACTIVE";
    private static final String BLOCKED = "BLOCKED";
    private static final String USER_ROLE = "USER";

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final RefreshTokenService refreshTokenService;
    private final AuthTokenService authTokenService;
    private final AuthUserMapper userMapper;
    private final AuthAuditService auditService;
    private final PasswordEncoder passwordEncoder;
    private final String dummyPasswordHash;

    public AuthService(UserRepository userRepository, RoleRepository roleRepository,
                       RefreshTokenRepository refreshTokenRepository,
                       RefreshTokenService refreshTokenService, AuthTokenService authTokenService,
                       AuthUserMapper userMapper, AuthAuditService auditService,
                       PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.refreshTokenService = refreshTokenService;
        this.authTokenService = authTokenService;
        this.userMapper = userMapper;
        this.auditService = auditService;
        this.passwordEncoder = passwordEncoder;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public UserResponse register(RegisterRequest request, String ip) {
        String username = normalize(request.username());
        String email = normalize(request.email());
        if (userRepository.existsByUsernameIgnoreCase(username) || userRepository.existsByEmailIgnoreCase(email)) {
            auditService.record("REGISTER", "FAILURE", null, username, ip, Map.of("reason", "duplicate_identity"));
            throw AuthException.conflict("Username or email is already registered");
        }
        RoleEntity userRole = roleRepository.findByCode(USER_ROLE).orElseThrow(() ->
                new IllegalStateException("Required USER role has not been seeded"));
        UserEntity user = UserEntity.create(username, email, passwordEncoder.encode(request.password()),
                request.firstName().trim(), request.lastName().trim(), ACTIVE);
        userRepository.saveAndFlush(user);
        user.getUserRoles().add(new UserRoleEntity(user, userRole));
        user = userRepository.save(user);
        auditService.record("REGISTER", "SUCCESS", null, username, ip, Map.of("assignedRole", USER_ROLE));
        return userMapper.toResponse(user);
    }

    @Transactional
    public TokenResponse login(LoginRequest request, String ip) {
        String username = normalize(request.username());
        UserEntity user = userRepository.findByUsernameIgnoreCase(username).orElse(null);
        if (user == null) {
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            auditService.record("LOGIN", "FAILURE", null, username, ip, Map.of("reason", "invalid_credentials"));
            throw AuthException.unauthorized();
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash()) || BLOCKED.equals(user.getStatus())) {
            auditService.record("LOGIN", "FAILURE", null, username, ip, Map.of("reason", "invalid_credentials"));
            throw AuthException.unauthorized();
        }
        user.setLastLoginAt(Instant.now());
        user = userRepository.save(user);
        TokenResponse response = issueTokens(user);
        auditService.record("LOGIN", "SUCCESS", user.getId(), username, ip, Map.of());
        return response;
    }

    @Transactional
    public TokenResponse refresh(String rawToken, String ip) {
        RefreshTokenEntity stored = refreshTokenRepository.findByTokenHashForUpdate(refreshTokenService.hash(rawToken))
                .orElse(null);
        if (stored == null) {
            auditService.record("REFRESH", "FAILURE", null, null, ip, Map.of("reason", "invalid_refresh_token"));
            throw AuthException.unauthorized();
        }
        Instant now = Instant.now();
        UserEntity user = stored.getUser();
        if (stored.getRevokedAt() != null || !stored.getExpiresAt().isAfter(now) || BLOCKED.equals(user.getStatus())) {
            auditService.record("REFRESH", "FAILURE", null, user.getUsername(), ip,
                    Map.of("reason", "invalid_refresh_token"));
            throw AuthException.unauthorized();
        }
        stored.setRevokedAt(now);
        refreshTokenRepository.save(stored);
        TokenResponse response = issueTokens(user);
        auditService.record("REFRESH", "SUCCESS", user.getId(), user.getUsername(), ip, Map.of());
        return response;
    }

    @Transactional
    public void logout(UUID userId, String rawToken, String ip) {
        String username = userRepository.findById(userId).map(UserEntity::getUsername).orElse(null);
        RefreshTokenEntity stored = refreshTokenRepository.findByTokenHash(refreshTokenService.hash(rawToken))
                .orElseThrow(AuthException::unauthorized);
        if (!stored.getUser().getId().equals(userId)) {
            auditService.record("LOGOUT", "FAILURE", userId, username, ip, Map.of("reason", "token_owner_mismatch"));
            throw AuthException.unauthorized();
        }
        if (stored.getRevokedAt() == null) {
            stored.setRevokedAt(Instant.now());
            refreshTokenRepository.save(stored);
        }
        auditService.record("LOGOUT", "SUCCESS", userId, username, ip, Map.of());
    }

    @Transactional(readOnly = true)
    public UserResponse currentUser(UUID userId) {
        return userRepository.findById(userId).map(userMapper::toResponse).orElseThrow(AuthException::notFound);
    }

    private TokenResponse issueTokens(UserEntity user) {
        String accessToken = authTokenService.issueAccessToken(user);
        String refreshToken = refreshTokenService.create(user);
        return new TokenResponse(accessToken, "Bearer", authTokenService.accessExpiresInSeconds(), refreshToken,
                userMapper.toTokenUser(user));
    }

    private String normalize(String value) {
        return value.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
