package com.bank.dcp.auth;

import com.bank.dcp.auth.security.AuthJwtProperties;
import java.time.Duration;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class AuthConfigurationTest {
    @Test
    void accessTtlCannotExceedAgreedRevocationWindow() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var properties = new AuthJwtProperties();
            properties.setPrivateKey("/test/private.pem");
            properties.setPublicKey("/test/public.pem");
            assertThat(validator.validate(properties)).isEmpty();
            properties.setAccessTtl(Duration.ofHours(1));
            assertThat(validator.validate(properties)).anyMatch(v -> v.getPropertyPath().toString().equals("accessTtlValid"));
            properties.setAccessTtl(Duration.ZERO);
            assertThat(validator.validate(properties)).isNotEmpty();
            properties.setAccessTtl(Duration.ofSeconds(-1));
            assertThat(validator.validate(properties)).isNotEmpty();
            properties.setAccessTtl(Duration.ofMinutes(15));
            properties.setRefreshTtl(Duration.ZERO);
            assertThat(validator.validate(properties)).anyMatch(v -> v.getPropertyPath().toString().equals("refreshTtlValid"));
        }
    }
}
