package com.teamflow.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import com.teamflow.realtime.dto.PingRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PingRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void acceptsValidNonce() {
        assertThat(validator.validate(new PingRequest("n".repeat(64), 1L))).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsBlankNonce(String nonce) {
        Set<ConstraintViolation<PingRequest>> violations = validator.validate(new PingRequest(nonce, 1L));
        assertThat(violations).extracting(v -> v.getPropertyPath().toString()).containsExactly("nonce");
    }

    @Test
    void rejectsNonceLongerThan64() {
        assertThat(validator.validate(new PingRequest("n".repeat(65), 1L))).hasSize(1);
    }
}
