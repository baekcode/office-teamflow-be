package com.teamflow.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.support.MutableClock;
import com.teamflow.support.TestJwt;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;

/** access 토큰 발급과 검증: 계약 클레임, 만료, 위조 서명, 내용 변조, issuer 불일치. */
class JwtTokenTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final JwtProperties props = TestJwt.properties();
    private final AccessTokenIssuer issuer = TestJwt.issuer(props, clock);
    private final JwtDecoder decoder = TestJwt.decoder(props, clock);

    /** 발급한 토큰은 HS256이고 sub·iss·iat·exp가 계약대로다. */
    @Test
    void issuesHs256TokenWithContractClaims() {
        // 1) 실행: 사용자 42의 토큰을 발급하고 디코드한다
        AccessTokenIssuer.IssuedAccessToken token = issuer.issue(42L);

        Jwt jwt = decoder.decode(token.value());

        // 2) 판정: 클레임(sub, iss, iat, exp 15분)과 HS256 헤더, 남은 수명 900초가 계약대로다
        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("teamflow");
        assertThat(jwt.getIssuedAt()).isEqualTo(clock.instant());
        assertThat(jwt.getExpiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(15)));
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
        assertThat(token.expiresInSeconds()).isEqualTo(900);
    }

    /** 만료(15분) 후 기본 허용 오차 60초를 넘기면 거부한다. */
    @Test
    void rejectsExpiredToken() {
        // 1) 준비: 발급 후 15분 + 61초가 지나게 한다
        String token = issuer.issue(1L).value();
        clock.advance(Duration.ofMinutes(15).plusSeconds(61));

        // 2) 실행·판정: 기본 허용 오차 60초를 넘었으므로 만료로 거부한다
        assertThatThrownBy(() -> decoder.decode(token))
                .isInstanceOf(JwtValidationException.class)
                .hasMessageContaining("expired");
    }

    /** 다른 키로 서명한 토큰은 거부한다. */
    @Test
    void rejectsTokenSignedWithAnotherKey() {
        // 1) 준비: 다른 키로 서명한 토큰을 만든다
        JwtProperties other = TestJwt.properties("another-secret-0123456789abcdef-ABCDEF", "teamflow");
        String forged = TestJwt.issuer(other, clock).issue(1L).value();

        // 2) 실행·판정: 서명이 맞지 않아 거부한다
        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(BadJwtException.class);
    }

    /** 서명은 그대로 두고 payload(sub)만 바꾼 토큰은 거부한다. */
    @Test
    void rejectsTamperedPayload() {
        // 1) 준비: 서명은 그대로 두고 payload만 sub=999로 바꿔치기한다
        String token = issuer.issue(1L).value();
        String[] parts = token.split("\\.");
        String evilPayload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"999\",\"iss\":\"teamflow\",\"exp\":" + (clock.instant().getEpochSecond() + 600) + "}")
                        .getBytes());
        String tampered = parts[0] + "." + evilPayload + "." + parts[2];

        // 2) 실행·판정: 서명 검증에 걸려 거부한다
        assertThatThrownBy(() -> decoder.decode(tampered)).isInstanceOf(BadJwtException.class);
    }

    /** iss가 다르면 거부한다. */
    @Test
    void rejectsIssuerMismatch() {
        // 1) 준비: 같은 키지만 다른 발급자(iss)로 토큰을 만든다
        JwtProperties otherIssuer = TestJwt.properties(TestJwt.SECRET, "someone-else");
        String token = TestJwt.issuer(otherIssuer, clock).issue(1L).value();

        // 2) 실행·판정: iss 검증에 걸려 거부한다
        assertThatThrownBy(() -> decoder.decode(token))
                .isInstanceOf(JwtValidationException.class)
                .hasMessageContaining("iss");
    }

    /** JWT 형식이 아니면 거부한다. */
    @Test
    void rejectsGarbage() {
        // 1) 실행·판정: JWT 형식이 아닌 값은 BadJwtException이다
        assertThatThrownBy(() -> decoder.decode("not-a-jwt")).isInstanceOf(BadJwtException.class);
    }
}
