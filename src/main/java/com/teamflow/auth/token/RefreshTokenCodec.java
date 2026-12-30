package com.teamflow.auth.token;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import org.springframework.stereotype.Component;

/** refresh 토큰 원문 생성(32바이트 난수, base64url)과 저장용 SHA-256 해시(hex 64자). */
@Component
public class RefreshTokenCodec {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom random = new SecureRandom();

    /** 추측할 수 없는 32바이트(256비트) 난수를 base64url 문자열로 만든다. JWT가 아니라 의미 없는 값이다. */
    public String generate() {
        // 1) 난수 생성: SecureRandom 32바이트(256비트)라 추측할 수 없고, base64url이라 쿠키 값으로 그대로 쓸 수 있다
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** DB 저장·조회용 SHA-256 해시. DB가 유출돼도 원문(쿠키 값)을 알 수 없게 원문은 저장하지 않는다. */
    public String hash(String rawToken) {
        // 1) 해시: DB 유출 시 원문을 되살릴 수 없게 SHA-256 hex만 저장·조회에 쓴다. 고엔트로피 난수라 솔트는 필요 없다
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }
}
