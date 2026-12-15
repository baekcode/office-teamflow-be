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

    static java.util.stream.Stream<String> invalidNonceBodies() {
        return java.util.stream.Stream.of(
                "{\"nonce\":\"\",\"clientTime\":1}",
                "{\"nonce\":\"   \",\"clientTime\":1}",
                "{\"nonce\":null,\"clientTime\":1}",
                "{\"clientTime\":1}",
                "{\"nonce\":\"" + "n".repeat(65) + "\",\"clientTime\":1}");
    }

    @ParameterizedTest
    @MethodSource("invalidNonceBodies")
    void invalidNonceReportsValidationFailed(String body) throws Exception {
        assertError(body, "VALIDATION_FAILED");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{not json",
            "{\"nonce\":\"a\",\"clientTime\":",
            "{\"nonce\":\"a\",\"clientTime\":\"abc\"}"
    })
    void unparsablePayloadReportsInvalidPayload(String body) throws Exception {
        assertError(body, "INVALID_PAYLOAD");
    }

    @ParameterizedTest
    @EnumSource(Transport.class)
    void errorGoesOnlyToSenderAndSessionStaysUsable(Transport transport) throws Exception {
        Connection a = connect(transport);
        Connection b = connect(transport);
        BlockingQueue<byte[]> errorsA = subscribe(a.session(), "/user/queue/errors");
        BlockingQueue<byte[]> errorsB = subscribe(b.session(), "/user/queue/errors");
        BlockingQueue<byte[]> pongsA = subscribe(a.session(), "/user/queue/pong");

        send(a.session(), "/app/ping", "{\"nonce\":\"\",\"clientTime\":1}");

        assertThat(receive(errorsA).get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(errorsB.poll(1, TimeUnit.SECONDS)).as("다른 세션에는 오류가 가지 않는다").isNull();
        assertThat(pongsA.poll(200, TimeUnit.MILLISECONDS)).as("검증 실패에는 pong이 없다").isNull();

        ping(a.session(), "after-error", 2L);
        assertThat(receive(pongsA).get("nonce").asText()).isEqualTo("after-error");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 64})
    void boundaryNonceLengthIsAccepted(int length) throws Exception {
        Connection connection = connect(Transport.NATIVE);
        BlockingQueue<byte[]> pongs = subscribe(connection.session(), "/user/queue/pong");

        ping(connection.session(), "n".repeat(length), 1L);

        assertThat(receive(pongs).get("nonce").asText()).hasSize(length);
    }

    private void assertError(String body, String expectedCode) throws Exception {
        Connection connection = connect(Transport.NATIVE);
        BlockingQueue<byte[]> errors = subscribe(connection.session(), "/user/queue/errors");

        send(connection.session(), "/app/ping", body);

        JsonNode error = receive(errors);
        assertThat(error.fieldNames()).toIterable().containsExactlyInAnyOrder("code", "message");
        assertThat(error.get("code").asText()).isEqualTo(expectedCode);
        assertThat(error.get("message").isTextual()).isTrue();
    }
}
