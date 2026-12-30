package com.teamflow.global.security;

import java.time.Clock;
import java.util.Objects;

import javax.crypto.SecretKey;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * HS256 JwtEncoder/JwtDecoder. 같은 JwtDecoder를 HTTP(resource server)와 STOMP CONNECT가 함께 쓴다.
 */
@Configuration
public class JwtConfig {

    /** 설정값을 검사해 HS256 서명 키를 만든다(비었거나 짧으면 기동 실패, local·test는 임시 키). */
    @Bean
    public SecretKey jwtSigningKey(JwtProperties properties) {
        return JwtSecretResolver.resolve(properties);
    }

    /** access 토큰 서명용 인코더. */
    @Bean
    public JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {
        // 1) 인코더: 디코더와 같은 비밀 키로 서명하는 Nimbus 인코더를 만든다
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtSigningKey));
    }

    /** access 토큰 검증용 디코더. 서명(HS256)과 아래 validator 규칙을 모두 통과해야 한다. */
    @Bean
    public JwtDecoder jwtDecoder(SecretKey jwtSigningKey, JwtProperties properties, Clock clock) {
        // 1) 디코더: 보안상 HS256만 받게 고정해 alg 바꿔치기(none 등)를 막는다
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtSigningKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();

        // 2) 클레임 검증: 아래 validator로 만료·발급자·필수 클레임을 확인한다
        decoder.setJwtValidator(validator(properties.issuer(), clock));
        return decoder;
    }

    /**
     * 토큰 클레임 검증 규칙: exp·nbf(시간, 기본 허용 오차 60초), iss 일치, exp와 sub 필수.
     * Clock을 받는 이유는 테스트에서 만료를 재현하기 위해서다.
     */
    static OAuth2TokenValidator<Jwt> validator(String issuer, Clock clock) {
        // 1) 검증 목록: 주입받은 시계로 만료를 판정하고(테스트에서 시간 조작 가능), iss 일치,
        //    exp·sub 필수를 함께 검사한다. sub가 비면 Principal을 만들 수 없으므로 거부한다
        JwtTimestampValidator timestamps = new JwtTimestampValidator();
        timestamps.setClock(clock);
        return new DelegatingOAuth2TokenValidator<>(
                timestamps,
                new JwtIssuerValidator(issuer),
                new JwtClaimValidator<Object>(JwtClaimNames.EXP, Objects::nonNull),
                new JwtClaimValidator<String>(JwtClaimNames.SUB, sub -> sub != null && !sub.isBlank()));
    }
}
