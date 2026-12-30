package com.teamflow.global.security;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * teamflow.jwt.* 설정. 비밀키 검증은 {@link JwtSecretResolver}에서 한다.
 */
@ConfigurationProperties(prefix = "teamflow.jwt")
public record JwtProperties(
        String secret,
        boolean allowEphemeralSecret,
        String issuer,
        Duration accessTokenTtl,
        Duration refreshTokenTtl
) {

    public JwtProperties {
        // 1) 기동 시 검증: issuer와 두 TTL이 없거나 0 이하이면 잘못된 토큰이 발급되지 않게 기동을 막는다
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("teamflow.jwt.issuer must be configured");
        }
        requirePositive("teamflow.jwt.access-token-ttl", accessTokenTtl);
        requirePositive("teamflow.jwt.refresh-token-ttl", refreshTokenTtl);
    }

    /** TTL이 없거나 0 이하이면 기동에 실패하게 한다. */
    private static void requirePositive(String key, Duration value) {
        // 1) 양수 확인: 0이나 음수 TTL은 즉시 만료 토큰이 되므로 설정 오류로 본다
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(key + " must be a positive duration");
        }
    }

    /** 비밀키 원문이 toString()으로 로그에 새지 않게 가린다. */
    @Override
    public String toString() {
        // 1) 문자열 표현: 보안상 secret은 ***로 가려 로그나 예외 메시지에 비밀값이 찍히지 않게 한다
        return "JwtProperties[secret=***, allowEphemeralSecret=" + allowEphemeralSecret
                + ", issuer=" + issuer + ", accessTokenTtl=" + accessTokenTtl
                + ", refreshTokenTtl=" + refreshTokenTtl + "]";
    }
}
