package com.teamflow.global.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * teamflow.jwt.secret을 HS256 키로 바꾼다.
 * <ul>
 *   <li>값이 있으면 UTF-8 바이트가 32바이트 이상이어야 한다. 짧으면 임시 키 허용 여부와 상관없이 실패한다.</li>
 *   <li>값이 없으면 allow-ephemeral-secret=true일 때만 임시 키(32바이트 난수)를 만들고 WARN을 남긴다.</li>
 * </ul>
 * 키 값은 어떤 경우에도 로그나 예외 메시지에 넣지 않는다.
 */
public final class JwtSecretResolver {

    public static final int MIN_SECRET_BYTES = 32;
    static final String ALGORITHM = "HmacSHA256";

    private static final Logger log = LoggerFactory.getLogger(JwtSecretResolver.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 정적 메서드만 쓰는 유틸리티 클래스다. */
    private JwtSecretResolver() {
    }

    /** 설정에서 HS256 키를 만든다. 규칙은 클래스 설명과 같다. */
    public static SecretKey resolve(JwtProperties properties) {
        // 1) 비밀값 없음: 허용된 프로필(local/test)에서만 실행 한 번용 임시 키를 만들고 WARN을 남긴다(키 값은 로그에 남기지 않는다).
        //    그 밖에서는 기동을 막아 운영에서 추측 가능한 키로 서명하는 일을 없앤다
        String secret = properties.secret();
        if (secret == null || secret.isBlank()) {
            if (!properties.allowEphemeralSecret()) {
                throw new IllegalStateException(
                        "teamflow.jwt.secret is empty. Set TEAMFLOW_JWT_SECRET (at least "
                                + MIN_SECRET_BYTES + " bytes).");
            }
            byte[] random = new byte[MIN_SECRET_BYTES];
            RANDOM.nextBytes(random);
            log.warn("TEAMFLOW_JWT_SECRET is not set. Using an ephemeral JWT signing key for this run only; "
                    + "all tokens become invalid on restart. Do not use this outside local/test.");
            return new SecretKeySpec(random, ALGORITHM);
        }

        // 2) 길이 검사: HS256 키는 32바이트(UTF-8 기준) 이상이어야 무차별 대입에 버틴다
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "teamflow.jwt.secret must be at least " + MIN_SECRET_BYTES + " bytes (got " + bytes.length + ").");
        }
        return new SecretKeySpec(bytes, ALGORITHM);
    }
}
