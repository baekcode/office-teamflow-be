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

/** PingRequest Bean Validation 규칙(nonce 1~64자, clientTime 필수). */
class PingRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    /** 검증기를 한 번 만든다. */
    @BeforeAll
    static void setUp() {
        // 1) 검증기 준비: 스프링 없이 Bean Validation만으로 제약을 확인하려고 기본 팩토리를 한 번 만든다
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    /** 검증기 팩토리를 닫는다. */
    @AfterAll
    static void tearDown() {
        factory.close();
    }

    /** 64자 nonce는 통과한다. */
    @Test
    void acceptsValidNonce() {
        // 1) 실행·판정: 64자 nonce와 clientTime이 있으면 위반이 없다
        assertThat(validator.validate(new PingRequest("n".repeat(64), 1L))).isEmpty();
    }

    /** null·빈 값·공백 nonce는 실패한다. */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsBlankNonce(String nonce) {
        // 1) 실행·판정: null·빈 값·공백 nonce는 nonce 위반 하나만 낸다
        Set<ConstraintViolation<PingRequest>> violations = validator.validate(new PingRequest(nonce, 1L));
        assertThat(violations).extracting(v -> v.getPropertyPath().toString()).containsExactly("nonce");
    }

    /** 65자 nonce는 실패한다. */
    @Test
    void rejectsNonceLongerThan64() {
        // 1) 실행·판정: 65자 nonce는 길이 위반이다
        assertThat(validator.validate(new PingRequest("n".repeat(65), 1L))).hasSize(1);
    }

    /** clientTime이 없으면 실패한다. */
    @Test
    void rejectsMissingClientTime() {
        // 1) 실행·판정: clientTime이 없으면 clientTime 위반이다
        assertThat(validator.validate(new PingRequest("a", null)))
                .extracting(v -> v.getPropertyPath().toString()).containsExactly("clientTime");
    }
}
