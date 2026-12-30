package com.teamflow.support;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.global.security.JwtConfig;
import com.teamflow.global.security.JwtProperties;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** 고정 키로 JwtEncoder/Decoder/AccessTokenIssuer를 만드는 테스트 도우미. */
public final class TestJwt {

    public static final String SECRET = "test-only-secret-0123456789abcdef-XYZ";
    public static final String ISSUER = "teamflow";

    /** 정적 메서드만 쓰는 테스트 도우미다. */
    private TestJwt() {
    }

    /** 키와 issuer를 지정한 JWT 설정(access 15분, refresh 14일). */
    public static JwtProperties properties(String secret, String issuer) {
        // 1) 테스트 설정: 운영 기본값과 같은 TTL(access 15분, refresh 14일)로 두고 임시 키는 끈다
        return new JwtProperties(secret, false, issuer, Duration.ofMinutes(15), Duration.ofDays(14));
    }

    /** 기본 테스트 키·issuer 설정. */
    public static JwtProperties properties() {
        return properties(SECRET, ISSUER);
    }

    /** 설정과 시계로 access 토큰 발급기를 만든다. */
    public static AccessTokenIssuer issuer(JwtProperties props, Clock clock) {
        // 1) 발급기: 운영 JwtConfig와 같은 경로로 키·인코더를 만들어, 테스트가 실제 서명 방식을 검증하게 한다
        JwtConfig config = new JwtConfig();
        return new AccessTokenIssuer(config.jwtEncoder(config.jwtSigningKey(props)), props, clock);
    }

    /** 설정과 시계로 운영 코드와 같은 검증 규칙의 디코더를 만든다. */
    public static JwtDecoder decoder(JwtProperties props, Clock clock) {
        // 1) 디코더: 운영 JwtConfig의 검증 규칙(HS256 고정, iss, exp, sub)을 그대로 쓴다
        JwtConfig config = new JwtConfig();
        return config.jwtDecoder(config.jwtSigningKey(props), props, clock);
    }

    /** 테스트 키의 UTF-8 바이트. */
    public static byte[] secretBytes() {
        return SECRET.getBytes(StandardCharsets.UTF_8);
    }
}
