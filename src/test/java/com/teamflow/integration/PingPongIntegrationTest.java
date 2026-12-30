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

    /**
     * 세 가지 전송 방식 모두에서 ping → pong 왕복이 되고, pong이 nonce·clientTime을 그대로 돌려주며
     * 필드 구성(nonce, clientTime, serverTime)과 JSON 타입이 문서 계약과 같은지 확인한다.
     * 필드 이름·타입이 어긋나면 프론트 타입과 어긋나 화면에서 깨지는 결함을 막는다.
     */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void pongEchoesNonceAndClientTime(Transport transport) throws Exception {
        // 1) 준비·실행: 연결하고 pong 큐를 구독한 뒤, 매번 다른 nonce와 현재 시각으로 ping을 보낸다
        Connection connection = connect(transport);
        BlockingQueue<byte[]> pongs = subscribe(connection.session(), "/user/queue/pong");
        String nonce = UUID.randomUUID().toString();
        long clientTime = System.currentTimeMillis();
        ping(connection.session(), nonce, clientTime);

        // 2) 판정: 필드 집합과 JSON 타입(문자열/정수)이 계약과 같고 nonce·clientTime이 그대로 돌아온다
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

    /**
     * 서로 다른 두 사용자가 동시에 구독해도 pong은 보낸 사용자에게만 간다는 것을 확인한다.
     * 개인 큐가 브로드캐스트처럼 동작해 남의 응답이 섞이는 결함을 막는다.
     */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void pongIsDeliveredOnlyToSender(Transport transport) throws Exception {
        // 1) 준비: 서로 다른 두 사용자가 각자 pong 큐를 구독한다
        Connection a = connect(transport);
        Connection b = connect(transport);
        BlockingQueue<byte[]> pongsA = subscribe(a.session(), "/user/queue/pong");
        BlockingQueue<byte[]> pongsB = subscribe(b.session(), "/user/queue/pong");

        // 2) A의 ping: A만 pong을 받고 B는 받지 않아야 한다
        ping(a.session(), "from-a", 1L);

        assertThat(receive(pongsA).get("nonce").asText()).isEqualTo("from-a");
        assertThat(pongsB.poll(1, TimeUnit.SECONDS)).as("B는 A의 pong을 받지 않는다").isNull();


        // 3) 반대 방향·구독 생존 확인: 위 null이 B의 구독이 죽어서가 아님을 보이려고 B도 ping을 보내
        //    B 자신의 pong만 받고 A는 받지 않는지 본다
        ping(b.session(), "from-b", 2L);
        assertThat(receive(pongsB).get("nonce").asText()).isEqualTo("from-b");
        assertThat(pongsA.poll(200, TimeUnit.MILLISECONDS)).as("A는 B의 pong을 받지 않는다").isNull();
    }

    /**
     * 같은 사용자가 두 세션(탭)으로 접속했을 때 pong이 요청을 보낸 세션에만 가는지 확인한다.
     * 사용자 단위로 전달돼 다른 탭에 엉뚱한 응답이 도착하는 결함을 막는다.
     */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void pongIsDeliveredOnlyToSendingSessionOfSameUser(Transport transport) throws Exception {
        // 1) 준비: 같은 사용자(userId)가 두 세션을 열고 각각 pong 큐를 구독한다
        long userId = newUserId();
        Connection first = connectAs(transport, userId);
        Connection second = connectAs(transport, userId);
        BlockingQueue<byte[]> pongsFirst = subscribe(first.session(), "/user/queue/pong");
        BlockingQueue<byte[]> pongsSecond = subscribe(second.session(), "/user/queue/pong");

        // 2) 첫 세션의 ping: 보낸 세션만 pong을 받고 같은 사용자의 다른 세션은 받지 않는다
        ping(first.session(), "from-first", 1L);

        assertThat(receive(pongsFirst).get("nonce").asText()).isEqualTo("from-first");
        assertThat(pongsSecond.poll(1, TimeUnit.SECONDS)).as("같은 사용자의 다른 세션은 받지 않는다").isNull();


        // 3) 반대 방향: 두 번째 세션이 보내면 두 번째 세션만 받는다
        ping(second.session(), "from-second", 2L);
        assertThat(receive(pongsSecond).get("nonce").asText()).isEqualTo("from-second");
        assertThat(pongsFirst.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    /** CONNECTED 프레임이 하트비트 10초/10초를 알리는지 확인한다. 끊긴 연결을 늦게 감지하거나 프록시 유휴 종료에 걸리는 결함을 막는다. */
    @Test
    void connectedFrameAdvertisesTenSecondHeartbeat() throws Exception {
        // 1) 실행·판정: 연결하고 CONNECTED 프레임의 heart-beat 헤더가 [10000, 10000]인지 본다
        Connection connection = connect(Transport.NATIVE);

        assertThat(connection.connectedHeaders().getHeartbeat()).containsExactly(10_000L, 10_000L);
    }
}
