package com.bank.dcp.auth;

import com.bank.dcp.auth.auth.dto.LoginRequest;
import com.bank.dcp.auth.auth.dto.RegisterRequest;
import com.bank.dcp.auth.auth.dto.TokenResponse;
import com.bank.dcp.auth.auth.service.AuthService;
import com.bank.dcp.auth.audit.service.AuthAuditService;
import com.bank.dcp.auth.common.AuthException;
import com.bank.dcp.auth.refresh.service.RefreshTokenService;
import com.bank.dcp.auth.user.dto.CreateUserRequest;
import com.bank.dcp.auth.user.dto.UserResponse;
import com.bank.dcp.auth.user.repository.UserRepository;
import com.bank.dcp.auth.user.service.BootstrapAdminRunner;
import com.bank.dcp.auth.user.service.UserManagementService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability
@SpringBootTest(properties = "dcp.prometheus.enabled=true")
@AutoConfigureMockMvc
@Testcontainers
class AuthIntegrationTest {
    private static final String PASSWORD = "Long-test-password-2026";
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8-alpine"))
            .withExposedPorts(6379);
    private static final Path KEY_DIRECTORY = generateKeys();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("auth.jwt.private-key", () -> KEY_DIRECTORY.resolve("private.pem").toString());
        registry.add("auth.jwt.public-key", () -> KEY_DIRECTORY.resolve("public.pem").toString());
        registry.add("auth.bootstrap-admin.username", () -> "administrator");
        registry.add("auth.bootstrap-admin.email", () -> "admin@example.test");
        registry.add("auth.bootstrap-admin.password", () -> PASSWORD);
        registry.add("auth.rate-limit.login-limit", () -> 1000);
        registry.add("auth.rate-limit.register-limit", () -> 1000);
        registry.add("auth.rate-limit.refresh-limit", () -> 1000);
        registry.add("auth.rate-limit.sensitive-limit", () -> 1000);
    }

    @Autowired AuthService auth;
    @Autowired UserManagementService users;
    @Autowired UserRepository userRepository;
    @Autowired RefreshTokenService refreshTokens;
    @Autowired AuthAuditService audit;
    @Autowired BootstrapAdminRunner bootstrap;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transaction;
    @Autowired JwtDecoder decoder;
    @Autowired org.springframework.security.oauth2.jwt.JwtEncoder encoder;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private UUID adminId;

    @Test
    void prometheusScrapeIsAvailableWhenEnabledAndCorrelationMatchesErrors() throws Exception {
        mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("jvm_memory_used_bytes")));
        mvc.perform(get("/api/v1/auth/me").header("X-Request-Id", "auth:correlation"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Request-Id", "auth:correlation"))
                .andExpect(jsonPath("$.traceId").value("auth:correlation"));
        var response = mvc.perform(get("/api/v1/auth/me").header("X-Request-Id", "invalid correlation"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        String id = response.getHeader("X-Request-Id");
        assertThat(UUID.fromString(id)).isNotNull();
        assertThat(json.readTree(response.getContentAsString()).path("traceId").asText()).isEqualTo(id);
        assertThat(org.slf4j.MDC.get("traceId")).isNull();
    }

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE users CASCADE");
        bootstrap.run(new DefaultApplicationArguments());
        adminId = userRepository.findByUsernameIgnoreCase("administrator").orElseThrow().getId();
    }

    @Test
    void migrationsSeedRolesAndBootstrapIsIdempotent() {
        assertThat(jdbc.queryForObject("select count(*) from roles", Long.class)).isEqualTo(5);
        bootstrap.run(new DefaultApplicationArguments());
        assertThat(userRepository.count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog", Long.class)).isEqualTo(5);
        assertThatThrownBy(() -> jdbc.update("insert into roles(id,code,name) values (?,?,?)",
                UUID.randomUUID(), "ADMIN", "duplicate")).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void registerNormalizesIdentityHashesPasswordAndNeverGrantsRequestedRoles() throws Exception {
        UserResponse user = register("member");
        assertThat(user.roles()).containsExactly("USER");
        assertThat(jdbc.queryForObject("select password_hash from users where id=?", String.class, user.id()))
                .startsWith("$argon2id$").doesNotContain(PASSWORD);
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "hacker", "email", "hacker@example.test",
                                "password", PASSWORD, "firstName", "A", "lastName", "B", "roles", List.of("ADMIN")))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThatThrownBy(() -> auth.register(new RegisterRequest("MEMBER", "other@example.test", PASSWORD, "A", "B"), "127.0.0.1"))
                .isInstanceOf(AuthException.class).extracting("status").isEqualTo(org.springframework.http.HttpStatus.CONFLICT);
    }

    @Test
    void loginSignsExpectedClaimsAndStoresOnlyRefreshDigest() {
        UserResponse user = register("member");
        TokenResponse tokens = login("member");
        var jwt = decoder.decode(tokens.accessToken());
        assertThat(jwt.getSubject()).isEqualTo(user.id().toString());
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("dcp-auth");
        assertThat(jwt.getAudience()).containsExactly("dcp-api");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("USER");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()).toSeconds()).isEqualTo(900);
        assertThat(jwt.getId()).isNotBlank();
        assertThat(tokens.expiresIn()).isEqualTo(900);
        assertThat(jdbc.queryForObject("select token_hash from refresh_tokens where user_id=?", String.class, user.id()))
                .isEqualTo(refreshTokens.hash(tokens.refreshToken())).hasSize(64).isNotEqualTo(tokens.refreshToken());
        assertThatThrownBy(() -> decoder.decode(tokens.accessToken().substring(0, tokens.accessToken().length() - 8) + "tampered"))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void refreshRotatesOnceAndLogoutRevokesItsToken() {
        UserResponse user = register("member");
        TokenResponse first = login("member");
        TokenResponse second = auth.refresh(first.refreshToken(), "127.0.0.1");
        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        assertUnauthorized(() -> auth.refresh(first.refreshToken(), "127.0.0.1"));
        auth.logout(user.id(), second.refreshToken(), "127.0.0.1");
        auth.logout(user.id(), second.refreshToken(), "127.0.0.1");
        assertUnauthorized(() -> auth.refresh(second.refreshToken(), "127.0.0.1"));
    }

    @Test
    void expiredRefreshAndWrongOwnerLogoutAreRejected() {
        register("member");
        TokenResponse first = login("member");
        assertUnauthorized(() -> auth.logout(adminId, first.refreshToken(), "127.0.0.1"));
        jdbc.update("update refresh_tokens set expires_at=now()-interval '1 second'");
        assertUnauthorized(() -> auth.refresh(first.refreshToken(), "127.0.0.1"));
    }

    @Test
    void failedLoginAuditSurvivesRollbackAndIpIsStoredAsInet() {
        assertUnauthorized(() -> auth.login(new LoginRequest("unknown", "wrong-password"), "2001:db8::1"));
        assertThat(jdbc.queryForObject("select count(*) from auth_audit_events where event_type='LOGIN' and outcome='FAILURE'", Long.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select host(ip) from auth_audit_events where event_type='LOGIN'", String.class))
                .isEqualTo("2001:db8::1");
        assertThat(jdbc.queryForObject("select details::text from auth_audit_events where event_type='LOGIN'", String.class))
                .doesNotContain("wrong-password");
    }

    @Test
    void successAuditRollsBackWithBusinessOperation() {
        transaction.executeWithoutResult(status -> {
            auth.register(new RegisterRequest("rolledback", "rollback@example.test", PASSWORD, "A", "B"), "127.0.0.1");
            status.setRollbackOnly();
        });
        assertThat(userRepository.existsByUsernameIgnoreCase("rolledback")).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from auth_audit_events where event_type='REGISTER'", Long.class)).isZero();
    }

    @Test
    void blockAndRoleReplacementRevokeRefreshAndLastAdminIsProtected() {
        UserResponse user = register("member");
        TokenResponse old = login("member");
        users.replaceRoles(user.id(), List.of("AUDITOR"), adminId, "127.0.0.1");
        assertUnauthorized(() -> auth.refresh(old.refreshToken(), "127.0.0.1"));
        TokenResponse auditor = login("member");
        assertThat(decoder.decode(auditor.accessToken()).getClaimAsStringList("roles")).containsExactly("AUDITOR");
        users.block(user.id(), null, adminId, "127.0.0.1");
        assertUnauthorized(() -> auth.refresh(auditor.refreshToken(), "127.0.0.1"));
        assertUnauthorized(() -> login("member"));
        assertBusinessRule(() -> users.block(adminId, null, adminId, "127.0.0.1"));
        assertBusinessRule(() -> users.replaceRoles(adminId, List.of("USER"), adminId, "127.0.0.1"));
        users.unblock(user.id(), adminId, "127.0.0.1");
        assertThat(login("member").user().roles()).containsExactly("AUDITOR");
    }

    @Test
    void concurrentRefreshHasExactlyOneWinner() throws Exception {
        register("member");
        TokenResponse first = login("member");
        List<Object> results = concurrently(() -> auth.refresh(first.refreshToken(), "127.0.0.1"),
                () -> auth.refresh(first.refreshToken(), "127.0.0.1"));
        assertThat(results.stream().filter(TokenResponse.class::isInstance)).hasSize(1);
        assertThat(results.stream().filter(AuthException.class::isInstance)).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where revoked_at is null", Long.class)).isEqualTo(1);
    }

    @Test
    void concurrentAdminBlocksLeaveOneActiveAdministrator() throws Exception {
        UUID second = createSecondAdmin();
        assertOneAdminSurvives(concurrently(() -> users.block(adminId, null, adminId, "127.0.0.1"),
                () -> users.block(second, null, adminId, "127.0.0.1")));
    }

    @Test
    void concurrentAdminRoleRemovalsLeaveOneActiveAdministrator() throws Exception {
        UUID second = createSecondAdmin();
        assertOneAdminSurvives(concurrently(() -> users.replaceRoles(adminId, List.of("USER"), adminId, "127.0.0.1"),
                () -> users.replaceRoles(second, List.of("USER"), adminId, "127.0.0.1")));
    }

    @Test
    void concurrentMixedAdminChangesLeaveOneActiveAdministrator() throws Exception {
        UUID second = createSecondAdmin();
        assertOneAdminSurvives(concurrently(() -> users.block(adminId, null, adminId, "127.0.0.1"),
                () -> users.replaceRoles(second, List.of("USER"), adminId, "127.0.0.1")));
    }

    @Test
    void concurrentLoginAndBlockCannotLeaveAnActiveSession() throws Exception {
        UserResponse user = register("member");
        concurrently(() -> login("member"), () -> users.block(user.id(), null, adminId, "127.0.0.1"));
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=? and revoked_at is null", Long.class, user.id())).isZero();
        assertUnauthorized(() -> login("member"));
    }

    @Test
    void concurrentRefreshAndBlockCannotLeaveAnActiveSession() throws Exception {
        UserResponse user = register("member");
        TokenResponse first = login("member");
        concurrently(() -> auth.refresh(first.refreshToken(), "127.0.0.1"),
                () -> users.block(user.id(), null, adminId, "127.0.0.1"));
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=? and revoked_at is null", Long.class, user.id())).isZero();
    }

    @Test
    void httpEndpointsEnforceRolesPartialUpdatesAndErrorEnvelope() throws Exception {
        register("member");
        String member = login("member").accessToken();
        String admin = login("administrator").accessToken();
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_ERROR"));
        mvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + member)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + member)).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("member")).andExpect(jsonPath("$.passwordHash").doesNotExist());
        mvc.perform(patch("/api/v1/users/" + adminId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"firstName\":\"Changed\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.firstName").value("Changed"));
        mvc.perform(patch("/api/v1/users/" + adminId).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lastName\":\"  \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/users?size=0").header("Authorization", "Bearer " + admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
        mvc.perform(get("/api/v1/users/" + UUID.randomUUID()).header("Authorization", "Bearer " + admin))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + admin)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/audit/auth").header("Authorization", "Bearer " + member)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/audit/auth").header("Authorization", "Bearer " + admin)).andExpect(status().isOk());
    }

    @Test
    void staleManagedRolesCannotBypassLastAdministratorProtection() {
        UserResponse member = register("member");
        transaction.executeWithoutResult(outer -> {
            var staleMember = userRepository.findById(member.id()).orElseThrow();
            assertThat(staleMember.getUserRoles()).singleElement()
                    .extracting(link -> link.getRole().getCode()).isEqualTo("USER");
            var separate = new TransactionTemplate(transaction.getTransactionManager());
            separate.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            separate.executeWithoutResult(inner -> {
                users.replaceRoles(member.id(), List.of("ADMIN"), adminId, "127.0.0.1");
                users.replaceRoles(adminId, List.of("USER"), adminId, "127.0.0.1");
            });
            assertBusinessRule(() -> users.block(member.id(), null, adminId, "127.0.0.1"));
            outer.setRollbackOnly();
        });
        assertThat(users.get(member.id()).roles()).containsExactly("ADMIN");
        assertThat(users.get(member.id()).status()).isEqualTo("ACTIVE");
    }

    @Test
    void concurrentRefreshAndRoleReplacementCannotKeepStaleRoleSession() throws Exception {
        UserResponse member = register("member");
        TokenResponse first = login("member");
        List<Object> results = concurrently(() -> auth.refresh(first.refreshToken(), "127.0.0.1"),
                () -> users.replaceRoles(member.id(), List.of("AUDITOR"), adminId, "127.0.0.1"));
        for (Object result : results) {
            if (result instanceof TokenResponse issued) {
                Long active = jdbc.queryForObject("select count(*) from refresh_tokens where token_hash=? and revoked_at is null",
                        Long.class, refreshTokens.hash(issued.refreshToken()));
                if (active == 1) assertThat(issued.user().roles()).containsExactly("AUDITOR");
            }
        }
        assertThat(users.get(member.id()).roles()).containsExactly("AUDITOR");
    }

    @Test
    void httpAuthLifecycleAndAdministrativeActionsUseRealPersistence() throws Exception {
        String admin = login("administrator").accessToken();
        String registerBody = json.writeValueAsString(new RegisterRequest("webmember", "web@example.test", PASSWORD, "A", "B"));
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.roles[0]").value("USER"));
        String loginBody = json.writeValueAsString(new LoginRequest("webmember", PASSWORD));
        var response = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var initial = json.readTree(response);
        var refreshedResponse = mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", initial.get("refreshToken").asText()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var refreshed = json.readTree(refreshedResponse);
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + refreshed.get("accessToken").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", refreshed.get("refreshToken").asText()))))
                .andExpect(status().isNoContent());
        String create = json.writeValueAsString(new CreateUserRequest("managed", "managed@example.test", PASSWORD, "A", "B", List.of("USER")));
        String created = mvc.perform(post("/api/v1/users").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content(create))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = json.readTree(created).get("id").asText();
        mvc.perform(get("/api/v1/users/" + id).header("Authorization", "Bearer " + admin)).andExpect(status().isOk());
        mvc.perform(put("/api/v1/users/" + id + "/roles").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"AUDITOR\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles[0]").value("AUDITOR"));
        mvc.perform(post("/api/v1/users/" + id + "/block").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("BLOCKED"));
        mvc.perform(post("/api/v1/users/" + id + "/unblock").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(get("/api/v1/users/not-a-uuid").header("Authorization", "Bearer " + admin)).andExpect(status().isBadRequest());
    }

    @Test
    void decoderRejectsExpiredTokenWithoutClockSkewAndMissingExpiryOrAudience() {
        var now = java.time.Instant.now();
        var header = org.springframework.security.oauth2.jwt.JwsHeader.with(
                org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.RS256).build();
        for (var claims : List.of(
                org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer("dcp-auth")
                        .subject(adminId.toString()).audience(List.of("dcp-api")).issuedAt(now.minusSeconds(901))
                        .expiresAt(now.minusSeconds(1)).build(),
                org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer("dcp-auth")
                        .subject(adminId.toString()).audience(List.of("dcp-api")).issuedAt(now).build(),
                org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer("dcp-auth")
                        .subject(adminId.toString()).issuedAt(now).expiresAt(now.plusSeconds(900)).build())) {
            String raw = encoder.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(header, claims)).getTokenValue();
            assertThatThrownBy(() -> decoder.decode(raw)).isInstanceOf(JwtException.class);
        }
    }

    @Test
    void refreshWaitingOnLogoutCannotIssueASuccessor() throws Exception {
        UserResponse member = register("member");
        TokenResponse initial = login("member");
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<TokenResponse>>();
            transaction.executeWithoutResult(status -> {
                userRepository.findByIdForUpdate(member.id()).orElseThrow();
                auth.logout(member.id(), initial.refreshToken(), "127.0.0.1");
                var started = new java.util.concurrent.CountDownLatch(1);
                pending.set(executor.submit(() -> {
                    started.countDown();
                    return auth.refresh(initial.refreshToken(), "127.0.0.1");
                }));
                assertThatCode(() -> assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()).doesNotThrowAnyException();
                assertThatThrownBy(() -> pending.get().get(150, TimeUnit.MILLISECONDS))
                        .isInstanceOf(java.util.concurrent.TimeoutException.class);
            });
            assertThatThrownBy(() -> pending.get().get(10, TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class).hasCauseInstanceOf(AuthException.class);
        }
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=? and revoked_at is null", Long.class, member.id())).isZero();
    }

    private UserResponse register(String username) {
        return auth.register(new RegisterRequest(username, username.toUpperCase() + "@EXAMPLE.TEST", PASSWORD, "First", "Last"), "127.0.0.1");
    }

    @Test
    void concurrentAdministratorsCanUpdateEachOtherWithoutAuditDeadlock() throws Exception {
        UUID second = createSecondAdmin();
        CyclicBarrier targetsLocked = new CyclicBarrier(2);
        var firstPatch = new com.bank.dcp.auth.user.dto.UpdateUserRequest();
        firstPatch.setFirstName("First updated");
        var secondPatch = new com.bank.dcp.auth.user.dto.UpdateUserRequest();
        secondPatch.setFirstName("Second updated");
        List<Object> results = concurrently(
                () -> transaction.execute(status -> {
                    userRepository.findByIdForUpdate(adminId).orElseThrow();
                    awaitBarrier(targetsLocked);
                    return users.update(adminId, firstPatch, second, "127.0.0.1");
                }),
                () -> transaction.execute(status -> {
                    userRepository.findByIdForUpdate(second).orElseThrow();
                    awaitBarrier(targetsLocked);
                    return users.update(second, secondPatch, adminId, "127.0.0.1");
                }));
        assertThat(results).allMatch(UserResponse.class::isInstance);
        assertThat(users.get(adminId).firstName()).isEqualTo("First updated");
        assertThat(users.get(second).firstName()).isEqualTo("Second updated");
    }

    private static void awaitBarrier(CyclicBarrier barrier) {
        try { barrier.await(10, TimeUnit.SECONDS); }
        catch (Exception exception) { throw new RuntimeException(exception); }
    }

    private TokenResponse login(String username) { return auth.login(new LoginRequest(username, PASSWORD), "127.0.0.1"); }

    private UUID createSecondAdmin() {
        return users.create(new CreateUserRequest("secondadmin", "second@example.test", PASSWORD, "A", "B", List.of("ADMIN")), adminId, "127.0.0.1").id();
    }

    private void assertOneAdminSurvives(List<Object> results) {
        assertThat(results.stream().filter(UserResponse.class::isInstance)).hasSize(1);
        assertThat(results.stream().filter(AuthException.class::isInstance).map(AuthException.class::cast))
                .singleElement().extracting(AuthException::getCode).isEqualTo("BUSINESS_RULE_VIOLATION");
        assertThat(jdbc.queryForObject("select count(*) from users u join user_roles ur on ur.user_id=u.id join roles r on ur.role_id=r.id where u.status='ACTIVE' and r.code='ADMIN'", Long.class)).isEqualTo(1);
    }

    private static void assertUnauthorized(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(AuthException.class).extracting("code").isEqualTo("AUTHENTICATION_ERROR");
    }

    private static void assertBusinessRule(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(AuthException.class).extracting("code").isEqualTo("BUSINESS_RULE_VIOLATION");
    }

    private static List<Object> concurrently(Callable<?> first, Callable<?> second) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(first, second).stream().map(action -> executor.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try { return (Object) action.call(); }
                catch (AuthException expected) { return expected; }
            })).toList();
            return List.of(tasks.get(0).get(20, TimeUnit.SECONDS), tasks.get(1).get(20, TimeUnit.SECONDS));
        }
    }

    private static Path generateKeys() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var pair = generator.generateKeyPair();
            Path directory = Files.createTempDirectory("dcp-auth-test-keys-");
            Files.writeString(directory.resolve("private.pem"), pem("PRIVATE KEY", pair.getPrivate().getEncoded()));
            Files.writeString(directory.resolve("public.pem"), pem("PUBLIC KEY", pair.getPublic().getEncoded()));
            directory.resolve("private.pem").toFile().deleteOnExit();
            directory.resolve("public.pem").toFile().deleteOnExit();
            directory.toFile().deleteOnExit();
            return directory;
        } catch (Exception exception) { throw new ExceptionInInitializerError(exception); }
    }

    private static String pem(String label, byte[] encoded) {
        return "-----BEGIN " + label + "-----\n" + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(encoded)
                + "\n-----END " + label + "-----\n";
    }
}
