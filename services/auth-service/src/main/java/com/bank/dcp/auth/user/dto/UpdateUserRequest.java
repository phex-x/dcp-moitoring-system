package com.bank.dcp.auth.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Частичное обновление. Отсутствующие значения и null пропускаются.")
public class UpdateUserRequest {
    @JsonSetter(nulls = Nulls.SKIP)
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") @Email @Size(max = 254)
    @Schema(description = "Электронная почта пользователя", example = "operator@example.test", nullable = true)
    private String email;

    @JsonSetter(nulls = Nulls.SKIP)
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") @Size(max = 100)
    @Schema(description = "Имя пользователя", example = "Иван", nullable = true)
    private String firstName;

    @JsonSetter(nulls = Nulls.SKIP)
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") @Size(max = 100)
    @Schema(description = "Фамилия пользователя", example = "Иванов", nullable = true)
    private String lastName;

    public String getEmail() { return email; }
    public void setEmail(
        @Schema(description = "Электронная почта пользователя", example = "operator@example.test", nullable = true) String email) { this.email = email; }
    public String getFirstName() { return firstName; }
    public void setFirstName(
        @Schema(description = "Имя пользователя", example = "Иван", nullable = true) String firstName) { this.firstName = firstName; }
    public String getLastName() { return lastName; }
    public void setLastName(
        @Schema(description = "Фамилия пользователя", example = "Иванов", nullable = true) String lastName) { this.lastName = lastName; }
}
