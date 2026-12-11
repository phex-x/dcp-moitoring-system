package com.bank.dcp.auth.user.service;

import com.bank.dcp.auth.audit.service.AuthAuditService;
import com.bank.dcp.auth.role.entity.RoleEntity;
import com.bank.dcp.auth.role.entity.UserRoleEntity;
import com.bank.dcp.auth.role.repository.RoleRepository;
import com.bank.dcp.auth.user.entity.UserEntity;
import com.bank.dcp.auth.user.repository.UserRepository;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@EnableConfigurationProperties(BootstrapAdminProperties.class)
public class BootstrapAdminRunner implements ApplicationRunner {
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final BootstrapAdminProperties properties;
    private final AuthAuditService auditService;

    public BootstrapAdminRunner(UserRepository userRepository, RoleRepository roleRepository,
                                PasswordEncoder passwordEncoder, BootstrapAdminProperties properties,
                                AuthAuditService auditService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        roleRepository.lockAdministratorRole().orElseThrow(() -> new IllegalStateException("ADMIN role is missing"));
        boolean adminExists = userRepository.count((root, query, cb) ->
                cb.and(cb.equal(root.get("status"), "ACTIVE"),
                        cb.equal(root.join("userRoles").join("role").get("code"), "ADMIN"))) > 0;
        if (adminExists) return;

        if (blank(properties.getUsername()) || blank(properties.getEmail()) || blank(properties.getPassword())) {
            throw new IllegalStateException("Bootstrap ADMIN credentials are required until an ADMIN account exists");
        }
        if (properties.getPassword().length() < 12 || properties.getPassword().length() > 128) {
            throw new IllegalStateException("Bootstrap ADMIN password must contain 12 to 128 characters");
        }
        String username = normalize(properties.getUsername());
        String email = normalize(properties.getEmail());
        if (userRepository.existsByUsernameIgnoreCase(username) || userRepository.existsByEmailIgnoreCase(email)) {
            throw new IllegalStateException("Bootstrap ADMIN username or email conflicts with an existing user");
        }
        RoleEntity adminRole = roleRepository.findByCode("ADMIN")
                .orElseThrow(() -> new IllegalStateException("Required ADMIN role has not been seeded"));
        UserEntity admin = UserEntity.create(username, email, passwordEncoder.encode(properties.getPassword()),
                properties.getFirstName() == null ? "Administrator" : properties.getFirstName().trim(),
                properties.getLastName() == null ? "" : properties.getLastName().trim(), "ACTIVE");
        userRepository.saveAndFlush(admin);
        admin.getUserRoles().add(new UserRoleEntity(admin, adminRole));
        userRepository.save(admin);
        auditService.record("BOOTSTRAP_ADMIN", "SUCCESS", null, username, null, Map.of());
    }

    private boolean blank(String value) { return value == null || value.isBlank(); }
    private String normalize(String value) { return value.trim().toLowerCase(Locale.ROOT); }
}
