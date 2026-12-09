package com.bank.dcp.auth.user.service;

import com.bank.dcp.auth.auth.dto.TokenUserResponse;
import com.bank.dcp.auth.user.dto.UserResponse;
import com.bank.dcp.auth.user.entity.UserEntity;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class AuthUserMapper {
    public UserResponse toResponse(UserEntity user) {
        return new UserResponse(user.getId(), user.getUsername(), user.getEmail(), user.getFirstName(),
                user.getLastName(), user.getStatus(), roleCodes(user), user.getCreatedAt(),
                user.getUpdatedAt(), user.getLastLoginAt());
    }

    public TokenUserResponse toTokenUser(UserEntity user) {
        return new TokenUserResponse(user.getId(), user.getUsername(), roleCodes(user));
    }

    public List<String> roleCodes(UserEntity user) {
        return user.getUserRoles().stream()
                .map(userRole -> userRole.getRole().getCode())
                .sorted()
                .toList();
    }
}
