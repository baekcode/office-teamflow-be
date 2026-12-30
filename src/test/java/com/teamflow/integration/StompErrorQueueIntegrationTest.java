package com.teamflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 잘못된 ping 페이로드는 보낸 세션의 /user/queue/errors로 ErrorMessage가 온다. message는 Locale 의존이라 code만 검증한다. */
class StompErrorQueueIntegrationTest extends StompIntegrationTestSupport {

    /** nonce가 비었거나 공백·null·누락·65자 초과인 잘못된 요청 본문들. */
    static java.util.stream.Stream<String> invalidNonceBodies() {
        // 1) 케이스 목록: nonce만 잘못된 본문(빈 값·공백·null·누락·65자)이고 clientTime은 정상이다
        return java.util.stream.Stream.of(
                "{\"nonce\":\"\",\"clientTime\":1}",
                "{\"nonce\":\"   \",\"clientTime\":1}",
                "{\"nonce\":null,\"clientTime\":1}",
                "{\"clientTime\":1}",
                "{\"nonce\":\"" + "n".repeat(65) + "\",\"clientTime\":1}");
    }

    /** 잘못된 nonce는 VALIDATION_FAILED로 보고되는지 확인한다. 검증이 빠져 빈 nonce가 그대로 되돌아가는 결함을 막는다. */
    @ParameterizedTest
    @MethodSource("invalidNonceBodies")
    void invalidNonceReportsValidationFailed(String body) throws Exception {
        // 1) 실행·판정: 잘못된 nonce 본문을 보내 VALIDATION_FAILED를 기대한다
        assertError(body, "VALIDATION_FAILED");
    }

    /** clientTime 누락·null은 VALIDATION_FAILED여야 한다. 원시 long 기본값 0으로 조용히 받아들이는 결함을 막는다. */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"nonce\":\"a\"}",
            "{\"nonce\":\"a\",\"clientTime\":null}"
    })
    void missingClientTimeReportsValidationFailed(String body) throws Exception {
        // 1) 실행·판정: clientTime이 없거나 null인 본문을 보내 VALIDATION_FAILED를 기대한다
        assertError(body, "VALIDATION_FAILED");
    }

    /**
     * 타입이 다르거나(문자열 "5", 5.5, boolean) 깨진 JSON은 INVALID_PAYLOAD로 보고되는지 확인한다.
     * 느슨한 타입 변환으로 "5"→5, 5.5→5 처럼 조용히 받아들이는 결함을 막는다.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"nonce\":\"a\",\"clientTime\":\"5\"}",
            "{\"nonce\":\"a\",\"clientTime\":5.5}",
            "{\"nonce\":\"a\",\"clientTime\":true}",
            "{\"nonce\":123,\"clientTime\":1}",
            "{\"nonce\":true,\"clientTime\":1}",
            "{not json",
            "{\"nonce\":\"a\",\"clientTime\":",
            "{\"nonce\":\"a\",\"clientTime\":\"abc\"}"
    })
    void unparsablePayloadReportsInvalidPayload(String body) throws Exception {
        // 1) 실행·판정: 타입이 다르거나 깨진 본문을 보내 INVALID_PAYLOAD를 기대한다
        assertError(body, "INVALID_PAYLOAD");
    }

    /**
     * 오류는 보낸 세션의 /user/queue/errors로만 가고, 오류 뒤에도 같은 세션이 계속 쓸 수 있는지 확인한다.
     * 다른 사용자에게 오류가 새거나 오류 한 번에 세션이 끊기는 결함을 막는다.
     */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void errorGoesOnlyToSenderAndSessionStaysUsable(Transport transport) throws Exception {
        // 1) 준비: 두 사용자가 연결하고, A는 errors·pong 큐를, B는 errors 큐를 구독한다
        Connection a = connect(transport);
        Connection b = connect(transport);
        BlockingQueue<byte[]> errorsA = subscribe(a.session(), "/user/queue/errors");
        BlockingQueue<byte[]> errorsB = subscribe(b.session(), "/user/queue/errors");
        BlockingQueue<byte[]> pongsA = subscribe(a.session(), "/user/queue/pong");

        // 2) 오류 유발·판정: A가 잘못된 ping을 보내면 A만 오류를 받고 B와 pong 큐에는 아무것도 가지 않는다
        send(a.session(), "/app/ping", "{\"nonce\":\"\",\"clientTime\":1}");

        assertThat(receive(errorsA).get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(errorsB.poll(1, TimeUnit.SECONDS)).as("다른 세션에는 오류가 가지 않는다").isNull();
        assertThat(pongsA.poll(200, TimeUnit.MILLISECONDS)).as("검증 실패에는 pong이 없다").isNull();


        // 3) 세션 지속 확인: 오류 뒤에도 같은 세션으로 정상 ping이 처리된다
        ping(a.session(), "after-error", 2L);
        assertThat(receive(pongsA).get("nonce").asText()).isEqualTo("after-error");
    }

    /** nonce 길이 경계(1자, 64자)는 정상 처리되는지 확인한다. 검증 범위를 하나씩 어긋나게 잡는 결함을 막는다. */
    @ParameterizedTest
    @ValueSource(ints = {1, 64})
    void boundaryNonceLengthIsAccepted(int length) throws Exception {
        // 1) 준비·실행: 경계 길이(1자, 64자) nonce로 ping을 보낸다
        Connection connection = connect(Transport.NATIVE);
        BlockingQueue<byte[]> pongs = subscribe(connection.session(), "/user/queue/pong");

        ping(connection.session(), "n".repeat(length), 1L);

// 2) 판정: 거부되지 않고 같은 길이의 nonce가 pong으로 돌아온다

        assertThat(receive(pongs).get("nonce").asText()).hasSize(length);
    }

    /** 본문을 보내 /user/queue/errors에 {code, message}만 담긴 오류가 기대 코드로 오는지 확인한다. */
    private void assertError(String body, String expectedCode) throws Exception {
        // 1) 준비·실행: 연결해 errors 큐를 구독하고 본문을 그대로 보낸다
        Connection connection = connect(Transport.NATIVE);
        BlockingQueue<byte[]> errors = subscribe(connection.session(), "/user/queue/errors");

        send(connection.session(), "/app/ping", body);

        // 2) 판정: 오류 메시지는 code·message 두 필드만 갖고 code가 기대값이며 message는 문자열이다(문구는 Locale 의존이라 검사하지 않음)
        JsonNode error = receive(errors);
        assertThat(error.fieldNames()).toIterable().containsExactlyInAnyOrder("code", "message");
        assertThat(error.get("code").asText()).isEqualTo(expectedCode);
        assertThat(error.get("message").isTextual()).isTrue();
    }
}
