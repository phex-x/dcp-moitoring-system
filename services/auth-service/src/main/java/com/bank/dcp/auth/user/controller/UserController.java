package com.bank.dcp.auth.user.controller;

import com.bank.dcp.auth.common.PageResponse;
import com.bank.dcp.auth.role.dto.ReplaceRolesRequest;
import com.bank.dcp.auth.role.dto.RoleResponse;
import com.bank.dcp.auth.user.dto.BlockUserRequest;
import com.bank.dcp.auth.user.dto.CreateUserRequest;
import com.bank.dcp.auth.user.dto.UpdateUserRequest;
import com.bank.dcp.auth.user.dto.UserResponse;
import com.bank.dcp.auth.user.service.UserManagementService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class UserController {
    private final UserManagementService userManagementService;

    public UserController(UserManagementService userManagementService) { this.userManagementService = userManagementService; }

    @GetMapping("/users")
    public PageResponse<UserResponse> list(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "username,asc") String sort) {
        return userManagementService.list(search, status, page, size, sort);
    }

    @GetMapping("/users/{id}")
    public UserResponse get(@PathVariable UUID id) { return userManagementService.get(id); }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse create(@Valid @RequestBody CreateUserRequest request,
                               @AuthenticationPrincipal Jwt jwt, HttpServletRequest servletRequest) {
        return userManagementService.create(request, UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @PatchMapping("/users/{id}")
    public UserResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateUserRequest request,
                               @AuthenticationPrincipal Jwt jwt, HttpServletRequest servletRequest) {
        return userManagementService.update(id, request, UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @PostMapping("/users/{id}/block")
    public UserResponse block(@PathVariable UUID id, @Valid @RequestBody(required = false) BlockUserRequest request,
                              @AuthenticationPrincipal Jwt jwt, HttpServletRequest servletRequest) {
        return userManagementService.block(id, request, UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @PostMapping("/users/{id}/unblock")
    public UserResponse unblock(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, HttpServletRequest servletRequest) {
        return userManagementService.unblock(id, UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @PutMapping("/users/{id}/roles")
    public UserResponse replaceRoles(@PathVariable UUID id, @Valid @RequestBody ReplaceRolesRequest request,
                                     @AuthenticationPrincipal Jwt jwt, HttpServletRequest servletRequest) {
        return userManagementService.replaceRoles(id, request.roles(), UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @GetMapping("/roles")
    public List<RoleResponse> roles() { return userManagementService.roles(); }
}
