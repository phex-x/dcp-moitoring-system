package com.bank.dcp.auth.user.service;

import com.bank.dcp.auth.audit.service.AuthAuditService;
import com.bank.dcp.auth.common.AuthException;
import com.bank.dcp.auth.common.PageResponse;
import com.bank.dcp.auth.refresh.repository.RefreshTokenRepository;
import com.bank.dcp.auth.role.dto.RoleResponse;
import com.bank.dcp.auth.role.entity.RoleEntity;
import com.bank.dcp.auth.role.entity.UserRoleEntity;
import com.bank.dcp.auth.role.repository.RoleRepository;
import com.bank.dcp.auth.user.dto.BlockUserRequest;
import com.bank.dcp.auth.user.dto.CreateUserRequest;
import com.bank.dcp.auth.user.dto.UpdateUserRequest;
import com.bank.dcp.auth.user.dto.UserResponse;
import com.bank.dcp.auth.user.entity.UserEntity;
import com.bank.dcp.auth.user.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Collection;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserManagementService {
    private static final String ACTIVE = "ACTIVE";
    private static final String BLOCKED = "BLOCKED";
    private static final String ADMIN = "ADMIN";

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthUserMapper mapper;
    private final AuthAuditService auditService;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    public UserManagementService(UserRepository userRepository, RoleRepository roleRepository,
                                 RefreshTokenRepository refreshTokenRepository,
                                 PasswordEncoder passwordEncoder, AuthUserMapper mapper,
                                 AuthAuditService auditService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.mapper = mapper;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserResponse> list(String search, String status, int page, int size, String sort) {
        Pageable pageable = pageable(page, size, sort);
        Specification<UserEntity> specification = (root, query, cb) -> {
            query.distinct(true);
            var predicates = cb.conjunction();
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
                predicates = cb.and(predicates, cb.or(
                        cb.like(cb.lower(root.get("username")), pattern),
                        cb.like(cb.lower(root.get("email")), pattern),
                        cb.like(cb.lower(root.get("firstName")), pattern),
                        cb.like(cb.lower(root.get("lastName")), pattern)));
            }
            if (status != null && !status.isBlank()) {
                String normalized = status.trim().toUpperCase(Locale.ROOT);
                if (!Set.of(ACTIVE, BLOCKED).contains(normalized)) {
                    throw validation("Unsupported user status");
                }
                predicates = cb.and(predicates, cb.equal(root.get("status"), normalized));
            }
            return predicates;
        };
        return PageResponse.from(userRepository.findAll(specification, pageable).map(mapper::toResponse));
    }

    @Transactional(readOnly = true)
    public UserResponse get(UUID id) {
        return userRepository.findById(id).map(mapper::toResponse).orElseThrow(AuthException::notFound);
    }

    @Transactional
    public UserResponse create(CreateUserRequest request, UUID actorId, String ip) {
        String username = normalize(request.username());
        String email = normalize(request.email());
        ensureIdentityAvailable(username, email, null);
        Set<String> roleCodes = normalizeRoleCodes(request.roles());
        List<RoleEntity> roles = requireRoles(roleCodes);
        UserEntity user = UserEntity.create(username, email, passwordEncoder.encode(request.password()),
                request.firstName().trim(), request.lastName().trim(), ACTIVE);
        userRepository.saveAndFlush(user);
        addRoles(user, roles);
        userRepository.save(user);
        auditService.record("USER_CREATE", "SUCCESS", actorId, null, ip, Map.of("targetUserId", user.getId().toString()));
        return mapper.toResponse(user);
    }

    @Transactional
    public UserResponse update(UUID id, UpdateUserRequest request, UUID actorId, String ip) {
        UserEntity user = requireLockedUser(id);
        if (request.getEmail() != null) {
            String email = normalize(request.getEmail());
            ensureIdentityAvailable(user.getUsername(), email, id);
            user.setEmail(email);
        }
        if (request.getFirstName() != null) user.setFirstName(request.getFirstName().trim());
        if (request.getLastName() != null) user.setLastName(request.getLastName().trim());
        userRepository.save(user);
        auditService.record("USER_UPDATE", "SUCCESS", actorId, null, ip, Map.of("targetUserId", id.toString()));
        return mapper.toResponse(user);
    }

    @Transactional
    public UserResponse block(UUID id, BlockUserRequest request, UUID actorId, String ip) {
        lockAdministrators();
        UserEntity user = requireLockedUser(id);
        if (BLOCKED.equals(user.getStatus())) return mapper.toResponse(user);
        if (ACTIVE.equals(user.getStatus()) && hasRole(user, ADMIN) && !hasOtherActiveAdmin(id)) {
            throw AuthException.businessRule("The last active ADMIN cannot be blocked");
        }
        user.setStatus(BLOCKED);
        userRepository.save(user);
        refreshTokenRepository.revokeAllActiveByUserId(id, Instant.now());
        Map<String, Object> details = request == null || request.reason() == null || request.reason().isBlank()
                ? Map.of("targetUserId", id.toString())
                : Map.of("targetUserId", id.toString(), "reason", request.reason().trim());
        auditService.record("USER_BLOCK", "SUCCESS", actorId, null, ip, details);
        return mapper.toResponse(user);
    }

    @Transactional
    public UserResponse unblock(UUID id, UUID actorId, String ip) {
        UserEntity user = requireLockedUser(id);
        user.setStatus(ACTIVE);
        userRepository.save(user);
        auditService.record("USER_UNBLOCK", "SUCCESS", actorId, null, ip, Map.of("targetUserId", id.toString()));
        return mapper.toResponse(user);
    }

    @Transactional
    public UserResponse replaceRoles(UUID id, Collection<String> requestedRoles, UUID actorId, String ip) {
        lockAdministrators();
        UserEntity user = requireLockedUser(id);
        Set<String> roleCodes = normalizeRoleCodes(requestedRoles);
        List<RoleEntity> roles = requireRoles(roleCodes);
        if (ACTIVE.equals(user.getStatus()) && hasRole(user, ADMIN)
                && !roleCodes.contains(ADMIN) && !hasOtherActiveAdmin(id)) {
            throw AuthException.businessRule("The last active ADMIN role cannot be removed");
        }
        user.getUserRoles().clear();
        userRepository.flush();
        addRoles(user, roles);
        userRepository.save(user);
        refreshTokenRepository.revokeAllActiveByUserId(id, Instant.now());
        auditService.record("USER_ROLES_REPLACE", "SUCCESS", actorId, null, ip,
                Map.of("targetUserId", id.toString(), "roles", roleCodes.stream().sorted().toList()));
        return mapper.toResponse(user);
    }

    @Transactional(readOnly = true)
    public List<RoleResponse> roles() {
        return roleRepository.findAll(Sort.by(Sort.Direction.ASC, "code")).stream()
                .map(role -> new RoleResponse(role.getCode(), role.getName(), role.getDescription()))
                .toList();
    }

    private void addRoles(UserEntity user, List<RoleEntity> roles) {
        for (RoleEntity role : roles) {
            user.getUserRoles().add(new UserRoleEntity(user, role));
        }
    }

    private boolean hasRole(UserEntity user, String code) {
        return user.getUserRoles().stream().anyMatch(link -> code.equals(link.getRole().getCode()));
    }

    private boolean hasOtherActiveAdmin(UUID exceptUserId) {
        Specification<UserEntity> specification = (root, query, cb) -> {
            query.distinct(true);
            return cb.and(
                    cb.equal(root.get("status"), ACTIVE),
                    cb.equal(root.join("userRoles").join("role").get("code"), ADMIN),
                    cb.notEqual(root.get("id"), exceptUserId));
        };
        return userRepository.count(specification) > 0;
    }

    private void lockAdministrators() {
        roleRepository.lockAdministratorRole().orElseThrow(() -> new IllegalStateException("ADMIN role is missing"));
        userRepository.lockActiveAdmins();
    }

    private UserEntity requireLockedUser(UUID id) {
        UserEntity user = userRepository.findByIdForUpdate(id).orElseThrow(AuthException::notFound);
        // Lock queries can return a previously managed instance after waiting for another transaction.
        entityManager.refresh(user, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        return user;
    }

    private List<RoleEntity> requireRoles(Set<String> codes) {
        List<RoleEntity> roles = roleRepository.findAllByCodeIn(codes);
        Map<String, RoleEntity> byCode = roles.stream().collect(Collectors.toMap(RoleEntity::getCode, Function.identity()));
        if (byCode.size() != codes.size()) throw validation("One or more role codes are invalid");
        return codes.stream().map(byCode::get).toList();
    }

    private Set<String> normalizeRoleCodes(Collection<String> codes) {
        if (codes == null || codes.isEmpty()) throw validation("At least one role is required");
        List<String> normalized = codes.stream().map(code -> code.trim().toUpperCase(Locale.ROOT)).toList();
        if (normalized.stream().distinct().count() != normalized.size()) {
            throw AuthException.conflict("Duplicate role assignment was requested");
        }
        return normalized.stream().collect(Collectors.toUnmodifiableSet());
    }

    private void ensureIdentityAvailable(String username, String email, UUID exceptId) {
        boolean usernameExists = userRepository.findByUsernameIgnoreCase(username)
                .filter(existing -> exceptId == null || !existing.getId().equals(exceptId)).isPresent();
        boolean emailExists = userRepository.findByEmailIgnoreCase(email)
                .filter(existing -> exceptId == null || !existing.getId().equals(exceptId)).isPresent();
        if (usernameExists || emailExists) throw AuthException.conflict("Username or email is already in use");
    }

    private String normalize(String value) { return value.trim().toLowerCase(Locale.ROOT); }

    private Pageable pageable(int page, int size, String sort) {
        if (page < 0 || size < 1 || size > 100) throw validation("Invalid pagination parameters");
        String[] parts = sort == null ? new String[] {"username", "asc"} : sort.split(",", -1);
        if (parts.length != 2 || !Set.of("username", "email", "firstName", "lastName", "status", "createdAt").contains(parts[0])) {
            throw validation("Unsupported user sort field");
        }
        Sort.Direction direction;
        try { direction = Sort.Direction.fromString(parts[1]); }
        catch (IllegalArgumentException exception) { throw validation("Invalid user sort direction"); }
        return PageRequest.of(page, size, Sort.by(direction, parts[0]));
    }

    private AuthException validation(String message) {
        return new AuthException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message);
    }
}
