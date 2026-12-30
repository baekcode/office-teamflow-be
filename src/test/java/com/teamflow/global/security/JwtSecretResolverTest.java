package com.teamflow.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** JWT 비밀키 규칙(빈 값·32바이트 미만이면 실패, 임시 키는 허용할 때만, 키 값은 로그에 없음)을 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
class JwtSecretResolverTest {

    /** 비밀키와 임시 키 허용 여부만 바꾼 설정. */
    private static JwtProperties props(String secret, boolean allowEphemeral) {
        // 1) 설정 만들기: 비밀값과 임시 키 허용 여부만 바꾸고 나머지는 운영 기본값으로 둔다
        return new JwtProperties(secret, allowEphemeral, "teamflow", Duration.ofMinutes(15), Duration.ofDays(14));
    }

    /** 임시 키를 허용하지 않으면 빈 비밀키는 기동 실패다. */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void failsWhenSecretMissingAndEphemeralNotAllowed(String secret) {
        // 1) 실행·판정: 비밀값이 없고 임시 키도 허용되지 않으면 환경 변수 이름을 알려 주며 기동을 막는다
        assertThatThrownBy(() -> JwtSecretResolver.resolve(props(secret, false)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TEAMFLOW_JWT_SECRET");
    }

    /** 32바이트 미만은 실패하고, 오류 메시지에 비밀키 값이 들어가지 않는다. */
    @Test
    void failsWhenSecretShorterThan32Bytes() {
        // 1) 준비: 31바이트 비밀값
        String shortSecret = "a".repeat(31);

        // 2) 실행·판정: 32바이트 기준을 알리되, 보안상 비밀값 자체는 메시지에 넣지 않는다
        assertThatThrownBy(() -> JwtSecretResolver.resolve(props(shortSecret, false)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32")
                .hasMessageNotContaining(shortSecret);
    }

    /** 짧은 키를 넣은 건 설정 실수이므로 임시 키 허용과 상관없이 실패한다. */
    @Test
    void shortSecretFailsEvenWhenEphemeralAllowed() {
        // 1) 실행·판정: 임시 키 허용은 비밀값이 없을 때만이고, 짧은 비밀값은 여전히 거부한다
        assertThatThrownBy(() -> JwtSecretResolver.resolve(props("short", true)))
                .isInstanceOf(IllegalStateException.class);
    }

    /** 길이는 글자 수가 아니라 UTF-8 바이트로 센다(한글 11자 = 33바이트). */
    @Test
    void countsUtf8BytesNotCharacters() {
        // 1) 실행·판정: 한글 11자는 33바이트라 32바이트 기준을 통과한다
        SecretKey key = JwtSecretResolver.resolve(props("가".repeat(11), false));
        assertThat(key.getEncoded()).hasSize(33);
    }

    /** 정확히 32바이트는 통과한다. */
    @Test
    void acceptsSecretOf32Bytes() {
        // 1) 실행·판정: 32바이트면 HmacSHA256 키가 된다
        SecretKey key = JwtSecretResolver.resolve(props("k".repeat(32), false));
        assertThat(key.getAlgorithm()).isEqualTo("HmacSHA256");
        assertThat(key.getEncoded()).hasSize(32);
    }

    /** 임시 키는 매번 다르고, WARN 로그는 남지만 키 값은 로그에 없다. */
    @Test
    void ephemeralKeyIsRandomAndLoggedWithoutValue(CapturedOutput output) {
        // 1) 실행: 비밀값 없이(빈 값, null) 임시 키를 두 번 만든다
        SecretKey first = JwtSecretResolver.resolve(props("", true));
        SecretKey second = JwtSecretResolver.resolve(props(null, true));

        // 2) 판정: 매번 다른 32바이트 키이고, WARN은 남기되 키 값(base64)은 로그에 없다
        assertThat(first.getEncoded()).hasSize(32).isNotEqualTo(second.getEncoded());
        assertThat(output.getOut()).contains("WARN").contains("ephemeral JWT signing key");
        String b64 = java.util.Base64.getEncoder().encodeToString(first.getEncoded());
        assertThat(output.getOut()).doesNotContain(b64);
    }

    /** JwtProperties.toString()에 비밀키가 나오지 않는다. */
    @Test
    void propertiesToStringHidesSecret() {
        // 1) 실행·판정: toString에 비밀값이 나오지 않는다
        assertThat(props("super-secret-value-0123456789abcdef", false).toString())
                .doesNotContain("super-secret-value");
    }
}
