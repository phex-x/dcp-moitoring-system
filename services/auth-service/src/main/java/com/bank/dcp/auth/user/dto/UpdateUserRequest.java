package com.bank.dcp.auth.user.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class UpdateUserRequest {
    @JsonSetter(nulls = Nulls.SKIP)
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") @Email @Size(max = 254)
    private String email;

    @JsonSetter(nulls = Nulls.SKIP)
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") @Size(max = 100)
    private String firstName;

    @JsonSetter(nulls = Nulls.SKIP)
    @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") @Size(max = 100)
    private String lastName;

    public String getEmail() { return email; }
    public void setEmail(
        String email) { this.email = email; }
    public String getFirstName() { return firstName; }
    public void setFirstName(
        String firstName) { this.firstName = firstName; }
    public String getLastName() { return lastName; }
    public void setLastName(
        String lastName) { this.lastName = lastName; }
}
