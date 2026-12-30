package com.teamflow.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.teamflow.realtime.dto.PingRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** STOMP용 엄격한 ObjectMapper가 타입 강제 변환을 막고, 원본 매퍼는 바꾸지 않는지 확인한다. */
class StrictJsonMapperTest {

    private final ObjectMapper base = new ObjectMapper();
    private final ObjectMapper strict = StrictJsonMapper.from(base);

    /** 타입이 맞는 JSON은 그대로 읽힌다. */
    @Test
    void readsWellTypedPayload() throws Exception {
        // 1) 실행·판정: 타입이 맞는 페이로드는 그대로 읽힌다
        PingRequest req = strict.readValue("{\"nonce\":\"a\",\"clientTime\":5}", PingRequest.class);
        assertThat(req.nonce()).isEqualTo("a");
        assertThat(req.clientTime()).isEqualTo(5L);
    }

    /** clientTime이 없거나 null이면 변환은 통과하고 null로 남겨 Bean Validation이 판정하게 한다. */
    @Test
    void missingOrNullClientTimeIsLeftForValidation() throws Exception {
        // 1) 실행·판정: 빠졌거나 null인 값은 매퍼가 막지 않고 null로 남겨 Bean Validation(@NotNull)이 판정하게 한다
        assertThat(strict.readValue("{\"nonce\":\"a\"}", PingRequest.class).clientTime()).isNull();
        assertThat(strict.readValue("{\"nonce\":\"a\",\"clientTime\":null}", PingRequest.class).clientTime()).isNull();
    }

    /** 문자열↔숫자↔불리언 사이의 자동 변환은 모두 실패한다. */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"nonce\":\"a\",\"clientTime\":\"5\"}",
            "{\"nonce\":\"a\",\"clientTime\":5.5}",
            "{\"nonce\":\"a\",\"clientTime\":true}",
            "{\"nonce\":5,\"clientTime\":1}",
            "{\"nonce\":1.5,\"clientTime\":1}",
            "{\"nonce\":true,\"clientTime\":1}"
    })
    void rejectsScalarCoercion(String json) {
        // 1) 실행·판정: 문자열·실수·불리언 사이의 강제 변환은 모두 MismatchedInputException이다
        assertThatThrownBy(() -> strict.readValue(json, PingRequest.class))
                .isInstanceOf(MismatchedInputException.class);
    }

    /** 복사본만 엄격해지고 REST용 원본 매퍼는 예전처럼 변환한다. */
    @Test
    void doesNotChangeTheBaseMapper() throws Exception {
        // 1) 실행·판정: 복사본만 엄격해지고 원본 매퍼는 여전히 강제 변환을 허용한다
        assertThat(base.readValue("{\"nonce\":5,\"clientTime\":\"5\"}", PingRequest.class).clientTime())
                .isEqualTo(5L);
    }
}
