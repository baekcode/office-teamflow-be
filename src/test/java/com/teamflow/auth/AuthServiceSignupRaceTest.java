package com.teamflow.auth;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.teamflow.auth.dto.SignupRequest;
import com.teamflow.auth.repository.RefreshTokenRepository;
import com.teamflow.auth.service.AuthService;
import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.auth.token.RefreshTokenCodec;
import com.teamflow.global.error.BusinessException;
import com.teamflow.global.error.ErrorCode;
import com.teamflow.support.TestJwt;
import com.teamflow.user.domain.User;
import com.teamflow.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.NoOpPasswordEncoder;

/** 사전 중복 확인을 통과한 뒤 유니크 제약에 걸리는 경합 상황을 409로 바꾸는지 확인한다. */
class AuthServiceSignupRaceTest {

    /** 중복 확인은 통과했지만 저장 시 유니크 제약에 걸리면(동시 가입) 409 코드로 바뀐다. */
    @Test
    @SuppressWarnings("deprecation")
    void uniqueViolationAfterExistsCheckBecomesEmailAlreadyExists() {
        // 1) 준비: 중복 확인은 통과하지만 저장에서 유니크 위반이 나는 상황(동시 가입에서 진 쪽)을 목으로 만든다
        UserRepository users = mock(UserRepository.class);
        when(users.existsByEmail("a@b.com")).thenReturn(false);
        when(users.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("uk_users_email"));
        Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        AccessTokenIssuer issuer = TestJwt.issuer(TestJwt.properties(), clock);
        AuthService service = new AuthService(users, mock(RefreshTokenRepository.class),
                NoOpPasswordEncoder.getInstance(), issuer, new RefreshTokenCodec(), TestJwt.properties(), clock);

        // 2) 실행·판정: 유니크 위반이 500이 아니라 EMAIL_ALREADY_EXISTS로 바뀐다
        assertThatThrownBy(() -> service.signup(new SignupRequest("a@b.com", "password123", "A")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorCode()).isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);
    }
}
