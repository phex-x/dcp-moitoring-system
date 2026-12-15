package com.bank.dcp.auth.user.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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

@Tag(name = "Пользователи и роли", description = "Управление пользователями; требуется роль ADMIN")
@RestController
@RequestMapping("/api/v1")
public class UserController {
    private final UserManagementService userManagementService;

    public UserController(UserManagementService userManagementService) { this.userManagementService = userManagementService; }

    @Operation(summary = "Список пользователей", description = "Требуется ADMIN. Поиск по логину, email, имени и фамилии. Нумерация страниц с 0; размер 1–100.")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/users")
    public PageResponse<UserResponse> list(
            @Parameter(description = "Поиск без учёта регистра по логину, email, имени и фамилии") @RequestParam(required = false) String search,
            @Parameter(description = "Статус: ACTIVE или BLOCKED") @RequestParam(required = false) String status,
            @Parameter(description = "Номер страницы с 0") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Размер страницы от 1 до 100") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "Поле и направление: username,email,firstName,lastName,status,createdAt; asc или desc") @RequestParam(defaultValue = "username,asc") String sort) {
        return userManagementService.list(search, status, page, size, sort);
    }

    @Operation(summary = "Получение пользователя", description = "Требуется ADMIN. Поиск по UUID.")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/users/{id}")
    public UserResponse get(@Parameter(description = "UUID пользователя") @PathVariable UUID id) { return userManagementService.get(id); }

    @Operation(summary = "Создание пользователя с ролями", description = "Требуется ADMIN. Логин и email нормализуются; роли должны существовать и не повторяться.")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse create(@Valid @RequestBody CreateUserRequest request,
                               @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Parameter(hidden = true) HttpServletRequest servletRequest) {
        return userManagementService.create(request, UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @Operation(summary = "Частичное обновление пользователя", description = "Требуется ADMIN. Отсутствующие поля и null пропускаются. Пустые имена и email отклоняются. Логин, пароль и роли не изменяются.")
    @SecurityRequirement(name = "bearerAuth")
    @PatchMapping("/users/{id}")
    public UserResponse update(@Parameter(description = "UUID пользователя") @PathVariable UUID id, @Valid @RequestBody UpdateUserRequest request,
                               @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Parameter(hidden = true) HttpServletRequest servletRequest) {
        return userManagementService.update(id, request, UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @Operation(summary = "Блокировка пользователя", description = "Требуется ADMIN. Тело с причиной необязательно. Отзывает активные refresh token. Последнего активного ADMIN блокировать нельзя.")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/users/{id}/block")
    public UserResponse block(@Parameter(description = "UUID пользователя") @PathVariable UUID id, @Valid @RequestBody(required = false) BlockUserRequest request,
                              @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Parameter(hidden = true) HttpServletRequest servletRequest) {
        return userManagementService.block(id, request, UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @Operation(summary = "Разблокировка пользователя", description = "Требуется ADMIN. Переводит пользователя в ACTIVE; отозванные refresh token не восстанавливаются.")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/users/{id}/unblock")
    public UserResponse unblock(@Parameter(description = "UUID пользователя") @PathVariable UUID id, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Parameter(hidden = true) HttpServletRequest servletRequest) {
        return userManagementService.unblock(id, UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @Operation(summary = "Полная замена ролей пользователя", description = "Требуется ADMIN. Нужна хотя бы одна существующая роль без повторов. Роль последнего активного ADMIN удалить нельзя. Активные refresh token отзываются.")
    @SecurityRequirement(name = "bearerAuth")
    @PutMapping("/users/{id}/roles")
    public UserResponse replaceRoles(@Parameter(description = "UUID пользователя") @PathVariable UUID id, @Valid @RequestBody ReplaceRolesRequest request,
                                     @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Parameter(hidden = true) HttpServletRequest servletRequest) {
        return userManagementService.replaceRoles(id, request.roles(), UUID.fromString(jwt.getSubject()), servletRequest.getRemoteAddr());
    }

    @Operation(summary = "Справочник ролей", description = "Требуется ADMIN. Роли отсортированы по коду.")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/roles")
    public List<RoleResponse> roles() { return userManagementService.roles(); }
}
