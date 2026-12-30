package com.teamflow.auth.token;

import java.time.Clock;
import java.time.Instant;

import com.teamflow.global.security.JwtProperties;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/** Access 토큰(JWT, HS256) 발급. 클레임: sub=userId, iss, iat, exp. */
@Component
public class AccessTokenIssuer {

    private final JwtEncoder jwtEncoder;
    private final JwtProperties properties;
    private final Clock clock;

    /** 인코더, JWT 설정, 시각 계산용 Clock을 주입받는다. */
    public AccessTokenIssuer(JwtEncoder jwtEncoder, JwtProperties properties, Clock clock) {
        this.jwtEncoder = jwtEncoder;
        this.properties = properties;
        this.clock = clock;
    }

    /** userId로 access 토큰을 발급한다. 만료는 지금 + access-token-ttl(기본 15분). */
    public IssuedAccessToken issue(Long userId) {
        // 1) 클레임: sub=userId, iss, iat, exp만 넣는다. 만료는 설정의 TTL을 따른다
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(String.valueOf(userId))
                .issuer(properties.issuer())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .build();

        // 2) 서명: HS256으로 서명하고, 클라이언트에 남은 수명(초)을 함께 알려 준다
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String value = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedAccessToken(value, properties.accessTokenTtl().toSeconds());
    }

    /** 발급한 access 토큰 문자열과 남은 유효 시간(초). */
    public record IssuedAccessToken(String value, long expiresInSeconds) {
    }
}
