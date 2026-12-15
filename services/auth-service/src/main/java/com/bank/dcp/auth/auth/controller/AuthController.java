package com.bank.dcp.auth.auth.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.bank.dcp.auth.auth.dto.LoginRequest;
import com.bank.dcp.auth.auth.dto.LogoutRequest;
import com.bank.dcp.auth.auth.dto.RefreshRequest;
import com.bank.dcp.auth.auth.dto.RegisterRequest;
import com.bank.dcp.auth.auth.dto.TokenResponse;
import com.bank.dcp.auth.auth.service.AuthService;
import com.bank.dcp.auth.user.dto.UserResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Аутентификация", description = "Регистрация, вход и управление сессией")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService authService;

    public AuthController(AuthService authService) { this.authService = authService; }

    @Operation(summary = "Регистрация пользователя", description = "Публичная операция. Создаёт пользователя без ролей; неизвестные поля отклоняются. Логин и email нормализуются.")
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest request, @Parameter(hidden = true) HttpServletRequest servletRequest) {
        return authService.register(request, servletRequest.getRemoteAddr());
    }

    @Operation(summary = "Вход по логину или email", description = "Публичная операция. Возвращает RS256 access JWT и непрозрачный refresh token. Неверный пароль и заблокированная учётная запись дают 401.")
    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest request, @Parameter(hidden = true) HttpServletRequest servletRequest) {
        return authService.login(request, servletRequest.getRemoteAddr());
    }

    @Operation(summary = "Обновление пары токенов", description = "Публичная операция. Одноразовая ротация refresh token; повторное использование отзывает всё семейство. Заблокированный пользователь не может обновить токены.")
    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request, @Parameter(hidden = true) HttpServletRequest servletRequest) {
        return authService.refresh(request.refreshToken(), servletRequest.getRemoteAddr());
    }

    @Operation(summary = "Завершение сессии", description = "Требует Bearer JWT. Отзывает refresh token текущего пользователя; access JWT действует до истечения срока.")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody LogoutRequest request, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
                       @Parameter(hidden = true) HttpServletRequest servletRequest) {
        authService.logout(UUID.fromString(jwt.getSubject()), request.refreshToken(), servletRequest.getRemoteAddr());
    }

    @Operation(summary = "Текущий пользователь", description = "Требует Bearer JWT. Возвращает актуальное состояние учётной записи и роли из БД.")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/me")
    public UserResponse me(@Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return authService.currentUser(UUID.fromString(jwt.getSubject()));
    }
}
