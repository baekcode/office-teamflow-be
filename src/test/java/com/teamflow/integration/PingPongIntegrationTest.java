package com.teamflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** README "STOMP > 0단계: ping/pong" 계약: 전송 방식별 왕복, 개인 전달, heartbeat. */
class PingPongIntegrationTest extends StompIntegrationTestSupport {

    @ParameterizedTest
    @EnumSource(Transport.class)
    void pongEchoesNonceAndClientTime(Transport transport) throws Exception {
        Connection connection = connect(transport);
        BlockingQueue<byte[]> pongs = subscribe(connection.session(), "/user/queue/pong");

        String nonce = UUID.randomUUID().toString();
        long clientTime = System.currentTimeMillis();
        ping(connection.session(), nonce, clientTime);

        JsonNode pong = receive(pongs);
        assertThat(pong.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("nonce", "clientTime", "serverTime");
        assertThat(pong.get("nonce").isTextual()).isTrue();
        assertThat(pong.get("nonce").asText()).isEqualTo(nonce);
        assertThat(pong.get("clientTime").isIntegralNumber()).isTrue();
        assertThat(pong.get("clientTime").asLong()).isEqualTo(clientTime);
        assertThat(pong.get("serverTime").isIntegralNumber()).isTrue();
        assertThat(pong.get("serverTime").asLong()).isPositive();
    }

    @ParameterizedTest
    @EnumSource(Transport.class)
    void pongIsDeliveredOnlyToSender(Transport transport) throws Exception {
        Connection a = connect(transport);
        Connection b = connect(transport);
        BlockingQueue<byte[]> pongsA = subscribe(a.session(), "/user/queue/pong");
        BlockingQueue<byte[]> pongsB = subscribe(b.session(), "/user/queue/pong");

        ping(a.session(), "from-a", 1L);

        assertThat(receive(pongsA).get("nonce").asText()).isEqualTo("from-a");
        assertThat(pongsB.poll(1, TimeUnit.SECONDS)).as("B는 A의 pong을 받지 않는다").isNull();

        // B의 구독이 살아 있었는지 확인: B가 받는 첫 메시지는 자기 pong이어야 한다.
        ping(b.session(), "from-b", 2L);
        assertThat(receive(pongsB).get("nonce").asText()).isEqualTo("from-b");
        assertThat(pongsA.poll(200, TimeUnit.MILLISECONDS)).as("A는 B의 pong을 받지 않는다").isNull();
    }

    @Test
    void connectedFrameAdvertisesTenSecondHeartbeat() throws Exception {
        Connection connection = connect(Transport.NATIVE);

        assertThat(connection.connectedHeaders().getHeartbeat()).containsExactly(10_000L, 10_000L);
    }
}
