package com.teamflow.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.teamflow.auth.domain.RefreshToken;
import com.teamflow.auth.dto.LoginRequest;
import com.teamflow.auth.dto.SignupRequest;
import com.teamflow.auth.repository.RefreshTokenRepository;
import com.teamflow.auth.service.AuthService;
import com.teamflow.auth.service.IssuedTokens;
import com.teamflow.auth.service.RefreshResult;
import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.auth.token.RefreshTokenCodec;
import com.teamflow.global.error.BusinessException;
import com.teamflow.global.error.ErrorCode;
import com.teamflow.global.security.JwtProperties;
import com.teamflow.support.MutableClock;
import com.teamflow.support.TestJwt;
import com.teamflow.user.dto.UserResponse;
import com.teamflow.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

/**
 * AuthService + 실제 JPA(H2)로 rotation, 재사용 감지, 만료, 로그아웃을 검증한다.
 * 조건부 UPDATE가 실제 SQL로 동작하는지 보기 위해 저장소는 목이 아니라 실제 H2를 쓴다.
 */
@DataJpaTest
@ActiveProfiles("test")
@Import({AuthService.class, RefreshTokenCodec.class, AuthServiceTest.Config.class})
class AuthServiceTest {

    static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    /** 테스트용 빈: 조작 가능한 시계, 고정 JWT 설정, 빠른 BCrypt(속도용). */
    @TestConfiguration
    static class Config {
        /** 테스트마다 START로 되돌리는 시계. */
        @Bean
        MutableClock mutableClock() {
            return new MutableClock(START);
        }

        /** 서비스가 쓰는 Clock을 조작 가능한 시계로 바꾼다. */
        @Bean
        @Primary
        Clock clock(MutableClock mutableClock) {
            return mutableClock;
        }

        /** 고정 키 JWT 설정. */
        @Bean
        @Primary
        JwtProperties testJwtProperties() {
            return TestJwt.properties();
        }

        /** 고정 키로 서명하는 발급기. */
        @Bean
        AccessTokenIssuer accessTokenIssuer(JwtProperties props, Clock clock) {
            return TestJwt.issuer(props, clock);
        }

        /** 테스트 속도를 위해 cost를 낮춘 BCrypt. */
        @Bean
        PasswordEncoder passwordEncoder() {
            // 1) 빠른 인코더: 테스트 속도를 위해 cost 4 BCrypt를 쓴다(운영 PBKDF2와 동작 계약은 같다)
            return new BCryptPasswordEncoder(4);
        }
    }

    @Autowired
    AuthService authService;
    @Autowired
    UserRepository userRepository;
    @Autowired
    RefreshTokenRepository refreshTokenRepository;
    @Autowired
    RefreshTokenCodec codec;
    @Autowired
    MutableClock clock;

    /** 테스트마다 시계를 되돌리고 alice를 가입시킨다(이메일·이름에 공백과 대문자를 섞어 정규화도 함께 확인). */
    @BeforeEach
    void signup() {
        // 1) 공통 준비: 시계를 START로 되돌리고(공유 빈이라 테스트끼리 오염 방지), 공백·대문자가 섞인 이메일로 가입한다
        clock.set(START);
        authService.signup(new SignupRequest("  Alice@Example.COM ", "password123", "  Alice  "));
    }

    /** alice로 로그인한다. */
    private IssuedTokens login() {
        return authService.login(new LoginRequest("alice@example.com", "password123"));
    }

    /** 원문 토큰에 해당하는 DB 행. */
    private RefreshToken stored(String raw) {
        // 1) 저장 행 조회: DB에는 해시만 있으므로 원문을 해시로 바꿔 찾는다
        return refreshTokenRepository.findByTokenHash(codec.hash(raw)).orElseThrow();
    }

    /** 폐기되지 않은 토큰 행. */
    private List<RefreshToken> activeTokens() {
        // 1) 살아 있는 토큰: 폐기되지 않은 행만 센다(만료 여부와 무관)
        return refreshTokenRepository.findAll().stream().filter(t -> !t.isRevoked()).toList();
    }

    /** 이메일은 소문자·공백 제거, 이름은 trim되고 비밀번호는 해시로 저장된다. */
    @Test
    void signupNormalizesEmailAndTrimsName() {
        // 1) 판정: 이메일은 소문자·공백 제거, 이름은 공백 제거로 저장되고 비밀번호는 원문이 아니다
        UserResponse user = UserResponse.from(userRepository.findByEmail("alice@example.com").orElseThrow());
        assertThat(user.email()).isEqualTo("alice@example.com");
        assertThat(user.name()).isEqualTo("Alice");
        assertThat(userRepository.findByEmail("alice@example.com").orElseThrow().getPasswordHash())
                .isNotEqualTo("password123");
    }

    /** 대소문자·공백만 다른 이메일도 중복으로 본다. */
    @Test
    void duplicateEmailIsRejectedAfterNormalization() {
        // 1) 실행·판정: 대소문자·공백만 다른 이메일도 같은 이메일로 보고 거부한다
        assertThatThrownBy(() -> authService.signup(new SignupRequest("ALICE@example.com ", "password123", "A2")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorCode()).isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);
    }

    /** 틀린 비밀번호와 없는 이메일이 같은 오류 코드다(가입 여부 노출 방지). */
    @Test
    void loginFailuresAreIndistinguishable() {
        // 1) 실행·판정: 틀린 비밀번호와 없는 이메일이 같은 INVALID_CREDENTIALS라 가입 여부를 알 수 없다
        assertThatThrownBy(() -> authService.login(new LoginRequest("alice@example.com", "wrong-password")))
                .extracting(e -> ((BusinessException) e).errorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS);
        assertThatThrownBy(() -> authService.login(new LoginRequest("nobody@example.com", "password123")))
                .extracting(e -> ((BusinessException) e).errorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS);
    }

    /** DB에는 refresh 원문이 아니라 64자 해시만 저장되고 만료는 14일 뒤다. */
    @Test
    void loginStoresOnlyHashOfRefreshToken() {
        // 1) 실행
        IssuedTokens tokens = login();

        // 2) 판정: 응답 계약(Bearer, 900초, 사용자)과, DB에는 64자 해시만 있고 만료가 14일 뒤인지 본다
        assertThat(tokens.body().tokenType()).isEqualTo("Bearer");
        assertThat(tokens.body().expiresIn()).isEqualTo(900);
        assertThat(tokens.body().user().email()).isEqualTo("alice@example.com");
        RefreshToken stored = stored(tokens.refreshToken());
        assertThat(stored.getTokenHash()).hasSize(64).isNotEqualTo(tokens.refreshToken());
        assertThat(stored.getExpiresAt()).isEqualTo(START.plus(Duration.ofDays(14)));
        assertThat(stored.isRevoked()).isFalse();
    }

    /** refresh하면 이전 토큰은 폐기되고 같은 family의 새 토큰이 생긴다. */
    @Test
    void refreshRotatesTokenWithinSameFamily() {
        // 1) 준비: 로그인해 첫 토큰을 받는다
        IssuedTokens first = login();

        // 2) 실행
        RefreshResult result = authService.refresh(first.refreshToken());

        // 3) 판정: 새 토큰이 나오고, 이전 토큰은 폐기, 새 토큰은 같은 family로 살아 있다
        assertThat(result).isInstanceOf(RefreshResult.Success.class);
        IssuedTokens second = ((RefreshResult.Success) result).tokens();
        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(stored(first.refreshToken()).isRevoked()).isTrue();
        assertThat(stored(second.refreshToken()).isRevoked()).isFalse();
        assertThat(stored(second.refreshToken()).getFamilyId()).isEqualTo(stored(first.refreshToken()).getFamilyId());
    }

    /** 이미 교체된 토큰을 다시 쓰면 재사용으로 보고 그 사용자의 모든 기기 토큰을 폐기한다. */
    @Test
    void reusingRotatedTokenRevokesAllTokensOfUser() {
        // 1) 준비: 두 기기로 로그인하고 첫 기기 토큰을 한 번 rotation한다
        IssuedTokens first = login();
        IssuedTokens otherDevice = login();
        IssuedTokens second = ((RefreshResult.Success) authService.refresh(first.refreshToken())).tokens();

        // 2) 실행: 이미 쓴 첫 토큰을 다시 보낸다(탈취 의심)
        RefreshResult reuse = authService.refresh(first.refreshToken());

        // 3) 판정: 재사용 감지이고, 다른 기기를 포함한 그 사용자의 모든 토큰이 폐기돼 더는 refresh할 수 없다
        assertThat(reuse).isEqualTo(new RefreshResult.Failure(true));
        assertThat(activeTokens()).isEmpty();
        assertThat(authService.refresh(second.refreshToken())).isInstanceOf(RefreshResult.Failure.class);
        assertThat(authService.refresh(otherDevice.refreshToken())).isInstanceOf(RefreshResult.Failure.class);
    }

    /** 만료된 토큰은 실패하지만 재사용으로 보지 않는다(다른 토큰을 폐기하지 않음). */
    @Test
    void expiredTokenFailsWithoutReuseDetection() {
        // 1) 준비: 로그인 뒤 14일 + 1초가 지나게 한다
        IssuedTokens tokens = login();
        clock.advance(Duration.ofDays(14).plusSeconds(1));

        // 2) 실행·판정: 단순 실패이고, 만료는 재사용이 아니므로 토큰을 폐기하지 않는다
        assertThat(authService.refresh(tokens.refreshToken())).isEqualTo(new RefreshResult.Failure(false));
        assertThat(stored(tokens.refreshToken()).isRevoked()).isFalse();
    }

    /** 모르는 값, null, 공백은 단순 실패다. */
    @Test
    void unknownOrBlankTokenFails() {
        // 1) 실행·판정: 모르는 값·null·공백은 모두 단순 실패
        assertThat(authService.refresh("unknown-token")).isEqualTo(new RefreshResult.Failure(false));
        assertThat(authService.refresh(null)).isEqualTo(new RefreshResult.Failure(false));
        assertThat(authService.refresh(" ")).isEqualTo(new RefreshResult.Failure(false));
    }

    /** 로그아웃은 그 로그인(family)만 폐기하고(다른 기기 로그인은 유지), 여러 번·빈 값으로 불러도 결과가 같다. */
    @Test
    void logoutRevokesFamilyAndIsIdempotent() {
        // 1) 준비: 두 기기로 로그인하고 첫 기기 토큰을 rotation한다
        IssuedTokens first = login();
        IssuedTokens otherDevice = login();
        IssuedTokens rotated = ((RefreshResult.Success) authService.refresh(first.refreshToken())).tokens();

        // 2) 실행: 같은 토큰으로 두 번, 그리고 null·모르는 값으로 logout한다
        authService.logout(rotated.refreshToken());
        authService.logout(rotated.refreshToken());
        authService.logout(null);
        authService.logout("unknown");

        // 3) 판정: 그 family만 폐기되고 다른 기기 토큰 하나는 살아 있다
        assertThat(stored(rotated.refreshToken()).isRevoked()).isTrue();
        assertThat(stored(otherDevice.refreshToken()).isRevoked()).isFalse();
        assertThat(activeTokens()).hasSize(1);
    }
}
