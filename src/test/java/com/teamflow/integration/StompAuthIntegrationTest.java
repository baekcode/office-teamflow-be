package com.teamflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.global.security.JwtProperties;
import com.teamflow.support.TestJwt;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.JwtEncoder;

/** docs/design.md "1단계 계약 > STOMP 변경": CONNECT 인증, SUBSCRIBE·SEND 권한, 사용자 간 격리. */
class StompAuthIntegrationTest extends StompIntegrationTestSupport {

    /** 만료된 토큰을 만들기 위해 과거 시계로 발급기를 직접 구성할 때 쓴다. */
    @Autowired
    JwtEncoder jwtEncoder;

    @Autowired
    JwtProperties jwtProperties;

    /**
     * 토큰이 없거나 잘못된 CONNECT(없음, 다른 키로 서명, 만료, 형식 오류, 빈 값, Basic 스킴, Bearer 접두사 없음)가
     * 세 전송 방식 모두에서 ERROR(UNAUTHORIZED) 뒤 연결 종료로 끝나는지 확인한다.
     * 인증 없이 소켓이 열려 이후 구독·전송이 가능해지는 결함을 막는다.
     */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void connectWithoutValidTokenIsRejected(Transport transport) throws Exception {
        // 1) 준비: 거부돼야 할 Authorization 값 목록. 없음 / 테스트 전용 키로 서명(서버 키와 달라 거부) /
        //    1시간 전 시계로 발급한 만료 토큰 / 형식 오류 / 빈 값 / Basic 스킴 / Bearer 접두사 없음
        Clock past = Clock.offset(Clock.systemUTC(), Duration.ofHours(-1));
        List<String> authorizations = java.util.Arrays.asList(
                null,
                "Bearer " + TestJwt.issuer(TestJwt.properties(), Clock.systemUTC()).issue(1L).value(),
                "Bearer " + new AccessTokenIssuer(jwtEncoder, jwtProperties, past).issue(1L).value(),
                "Bearer a.b.c",
                "Bearer ",
                "Basic dXNlcjpwYXNz",
                accessTokenIssuer.issue(1L).value());

        // 2) 실행·판정: 값마다 CONNECT를 시도해 ERROR(UNAUTHORIZED)를 받고 CONNECT가 성공하지 않으며,
        //    ERROR 뒤 연결이 닫혀 CONNECT future가 실패하는지(닫히지 않으면 타임아웃) 본다
        for (String authorization : authorizations) {
            SessionEvents events = new SessionEvents();
            var future = openSession(transport, ALLOWED_ORIGIN, authorization, events);

            assertThat(events.errorFrames.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    .as("ERROR message 헤더 (%s)", authorization).isEqualTo("UNAUTHORIZED");
            try {
                future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                throw new AssertionError("CONNECT가 성공했다: " + authorization);
            } catch (ExecutionException expected) {
            } catch (TimeoutException e) {
                throw new AssertionError("ERROR 뒤에 연결이 닫히지 않았다: " + authorization, e);
            }
            assertThat(events.connected).isEmpty();
        }
    }

    /** 유효한 토큰이면 세 방식 모두 CONNECT가 성공하고 user-name이 userId로 설정되는지 확인한다. 거부 테스트가 전부 거부해서 통과한 것이 아님을 보인다. */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void connectWithValidTokenSucceeds(Transport transport) throws Exception {
        // 1) 실행·판정: 유효한 토큰이면 연결이 유지되고 user-name 헤더가 숫자 userId이다
        Connection connection = connect(transport);

        assertThat(connection.session().isConnected()).isTrue();
        assertThat(connection.connectedHeaders().getFirst("user-name")).matches("\\d+");
    }

    /**
     * /user/queue 밖(/topic, /queue, /user/topic, /app)을 SUBSCRIBE하면 FORBIDDEN 오류 후 연결이 닫히는지 확인한다.
     * 1단계에는 보드 권한 모델이 없으므로 공용 목적지를 열어 두면 누구나 엿볼 수 있게 되는 결함을 막는다.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "/topic/boards/1", "/topic/anything", "/topic/**",
            "/queue/pong", "/queue/**", "/user/topic/x", "/app/ping"
    })
    void subscribeOutsideUserQueueIsForbidden(String destination) throws Exception {
        // 1) 준비·실행: 정상 연결 뒤 허용되지 않는 destination을 구독한다
        Connection connection = connect(Transport.NATIVE);

        connection.session().subscribe(destination, new SessionEvents());

        // 2) 판정: 서버가 FORBIDDEN ERROR를 보내고 연결을 닫아야 한다
        assertForbiddenAndClosed(connection);
    }

    /** 정상 개인 큐(/user/queue/pong, errors) 구독은 막히지 않는지 확인한다. 과도한 차단으로 정상 기능이 깨지는 결함을 막는다. */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void userQueueSubscriptionIsAllowed(Transport transport) throws Exception {
        // 1) 실행: 정상 개인 큐 두 곳을 구독한다(등록될 때까지 기다림)
        Connection connection = connect(transport);

        subscribe(connection.session(), "/user/queue/pong");
        subscribe(connection.session(), "/user/queue/errors");

        assertThat(connection.events().errorFrames.poll(500, TimeUnit.MILLISECONDS)).isNull();
        assertThat(connection.session().isConnected()).isTrue();
    }

    /** /app 밖으로 SEND하면 FORBIDDEN 후 연결이 닫히는지 확인한다. 클라이언트가 브로커 목적지(남의 개인 큐 포함)에 직접 발행하는 결함을 막는다. */
    @ParameterizedTest
    @ValueSource(strings = {"/topic/boards/1", "/queue/pong", "/user/1/queue/pong"})
    void sendOutsideAppPrefixIsForbidden(String destination) throws Exception {
        // 1) 준비·실행: 정상 연결 뒤 /app 밖 destination으로 SEND한다
        Connection connection = connect(Transport.NATIVE);

        send(connection.session(), destination, "{}");

        // 2) 판정: 서버가 FORBIDDEN ERROR를 보내고 연결을 닫아야 한다
        assertForbiddenAndClosed(connection);
    }

    /**
     * 결함 ①(패턴 SUBSCRIBE로 남의 큐 엿보기)을 막는지 확인한다.
     * simple broker는 구독 destination을 Ant 패턴으로 해석하고, {name:regex}의 정규식을 그대로 이어 붙인다.
     * /user/queue/ 로 시작하기만 하면 허용하는 검사는 다른 세션의 개인 메시지를 훔쳐보는 구독을 막지 못할 수 있다.
     * 판정: 공격자가 패턴으로 구독한 뒤 피해자가 ping을 보내도 공격자 수신함은 비어 있어야 한다(거부든 무해화든 무관).
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "/user/queue/{x:.*)|(.*}",
            "/user/queue/*",
            "/user/queue/**"
    })
    void patternSubscriptionNeverReceivesAnotherUsersMessages(String pattern) throws Exception {
        // 1) 준비: 피해자는 정상 pong 큐를 구독하고, 공격자는 패턴 destination으로 구독해 받은 프레임을 stolen에 모은다
        Connection victim = connect(Transport.NATIVE);
        Connection attacker = connect(Transport.NATIVE);
        BlockingQueue<byte[]> victimPongs = subscribe(victim.session(), "/user/queue/pong");
        BlockingQueue<byte[]> stolen = new LinkedBlockingQueue<>();
        attacker.session().subscribe(pattern, new SessionEvents() {
            @Override
            public void handleFrame(org.springframework.messaging.simp.stomp.StompHeaders headers, Object payload) {
                // 1) 수신 기록: 공격자가 이 구독으로 받은 프레임을 전부 stolen에 모아 판정에 쓴다
                stolen.add((byte[]) payload);
            }
        });
        // 2) 공격 재현: 서버가 구독을 거부(ERROR)하든 허용하든 처리가 끝날 시간을 준 뒤, 피해자가 ping을 보낸다.
        //    피해자 자신은 정상 수신해야 이 테스트가 "아무도 못 받아서" 통과한 것이 아님을 보장한다
        attacker.events().errorFrames.poll(1, TimeUnit.SECONDS);
        ping(victim.session(), "victim-secret", 1L);
        assertThat(receive(victimPongs).get("nonce").asText()).isEqualTo("victim-secret");

        // 3) 판정: 공격자의 수신함은 비어 있어야 한다
        byte[] leaked = stolen.poll(1, TimeUnit.SECONDS);
        assertThat(leaked == null ? null : new String(leaked))
                .as("공격자가 %s 구독으로 받은 남의 메시지", pattern).isNull();
    }

    /**
     * 결함 ②(MESSAGE 프레임 위조)를 막는지 확인한다.
     * SEND 대신 MESSAGE 명령 프레임을 직접 보내도 브로커 destination에 발행할 수 없어야 한다.
     * STOMP 클라이언트 라이브러리는 이런 프레임을 만들지 않으므로 원시 WebSocket으로 보낸다.
     */
    @Test
    void clientCannotInjectMessageFrameIntoAnotherUsersQueue() throws Exception {
        // 1) 준비: 피해자가 pong 큐를 구독한다
        long victimId = newUserId();
        Connection victim = connectAs(Transport.NATIVE, victimId);
        BlockingQueue<byte[]> victimPongs = subscribe(victim.session(), "/user/queue/pong");

        // 2) 공격 재현: 공격자가 정상 토큰으로 원시 WebSocket CONNECT를 한 뒤,
        //    서버만 보낼 수 있는 MESSAGE 프레임을 피해자의 개인 큐 목적지로 직접 보낸다
        BlockingQueue<String> attackerFrames = new LinkedBlockingQueue<>();
        WebSocket attacker = rawSocket(attackerFrames);
        attacker.sendText("CONNECT\naccept-version:1.2\nheart-beat:0,0\nAuthorization:" + bearer(newUserId())
                + "\n\n\0", true).join();
        assertThat(attackerFrames.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS)).startsWith("CONNECTED");
        attacker.sendText("MESSAGE\ndestination:/user/" + victimId + "/queue/pong\ncontent-type:application/json\n\n"
                + "{\"nonce\":\"forged\",\"clientTime\":1,\"serverTime\":1}\0", true).join();

        // 3) 판정: 위조가 통과했다면 수 ms 안에 도착하므로, 2초 기다려도 피해자 수신함이 비어 있어야 한다
        byte[] received = victimPongs.poll(2, TimeUnit.SECONDS);
        attacker.abort();
        assertThat(received == null ? null : new String(received))
                .as("다른 사용자가 MESSAGE 프레임으로 넣은 가짜 메시지").isNull();
    }

    /** STOMP 라이브러리를 거치지 않는 원시 WebSocket을 열고 받은 텍스트 프레임을 frames에 쌓는다. */
    private WebSocket rawSocket(BlockingQueue<String> frames) {
        // 1) 원시 연결: STOMP 클라이언트를 거치지 않고 허용 origin으로 WebSocket을 열어, 서버가 보낸 텍스트 프레임을 frames에 쌓는다.
        //    프레임을 직접 만들어 보내야 하는 공격 재현에 쓴다
        return HttpClient.newHttpClient().newWebSocketBuilder()
                .header("Origin", ALLOWED_ORIGIN)
                .buildAsync(URI.create(url(Transport.NATIVE)), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
                        // 1) 프레임 수신: 받은 텍스트를 기록하고 다음 프레임을 요청한다(요청하지 않으면 수신이 멈춘다)
                        frames.add(data.toString());
                        socket.request(1);
                        return null;
                    }
                })
                .orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .join();
    }

    /** FORBIDDEN ERROR 프레임을 받고 연결이 닫혔는지 확인한다. */
    private void assertForbiddenAndClosed(Connection connection) throws InterruptedException {
        // 1) 판정: ERROR 프레임의 message가 FORBIDDEN이고, 그 뒤 연결이 닫혀야 한다
        assertThat(connection.events().errorFrames.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo("FORBIDDEN");
        assertThat(connection.events().closed.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("연결 종료").isTrue();
    }
}
