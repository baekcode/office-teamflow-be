package com.teamflow.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.Principal;
import java.time.Duration;
import java.time.Instant;

import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.support.MutableClock;
import com.teamflow.support.TestJwt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

/** STOMP 인바운드 인터셉터 규칙: CONNECT 인증, 명령 허용 목록, SUBSCRIBE·SEND destination 허용 목록, ERROR 코드 변환. */
class StompAuthChannelInterceptorTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final JwtProperties props = TestJwt.properties();
    private final AccessTokenIssuer issuer = TestJwt.issuer(props, clock);
    private final StompAuthChannelInterceptor interceptor =
            new StompAuthChannelInterceptor(TestJwt.decoder(props, clock), new StompDestinationPolicy());
    private final MessageChannel channel = (m, t) -> true;

    private static final Principal USER = () -> "7";

    /** 명령·destination·Authorization·Principal을 지정해 클라이언트 프레임을 만든다. */
    private Message<byte[]> frame(StompCommand command, String destination, String authorization, Principal user) {
        // 1) 프레임 만들기: 명령·목적지·Authorization·Principal 중 준 값만 채워, 실제 클라이언트 프레임처럼 인터셉터에 넣을 메시지를 만든다
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId("s1");
        if (destination != null) {
            accessor.setDestination(destination);
        }
        if (authorization != null) {
            accessor.addNativeHeader("Authorization", authorization);
        }
        if (user != null) {
            accessor.setUser(user);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    /** 실행해서 StompAuthException의 코드를 돌려준다. 예외가 없으면 null. */
    private String code(Runnable r) {
        // 1) 거부 코드 꺼내기: 통과하면 null, 거부되면 StompAuthException의 코드를 돌려줘 판정을 한 줄로 쓰게 한다
        try {
            r.run();
            return null;
        } catch (StompAuthException ex) {
            return ex.code();
        }
    }

    /** 유효한 토큰이면 Principal 이름이 userId다(@SendToUser가 이 값으로 전달한다). */
    @Test
    void connectWithValidTokenSetsPrincipalNamedByUserId() {
        // 1) 준비: 사용자 7의 유효한 토큰으로 CONNECT 프레임을 만든다
        Message<byte[]> msg = frame(StompCommand.CONNECT, null, "Bearer " + issuer.issue(7L).value(), null);

        // 2) 실행
        interceptor.preSend(msg, channel);

        // 3) 판정: Principal 이름이 userId("7")라 /user 개인 큐 라우팅에 그대로 쓰인다
        Principal user = StompHeaderAccessor.wrap(msg).getUser();
        assertThat(user).isNotNull();
        assertThat(user.getName()).isEqualTo("7");
    }

    /** 소문자 authorization 헤더도 받는다. */
    @Test
    void connectAcceptsLowercaseHeaderName() {
        // 1) 준비: 헤더 이름을 소문자 authorization으로 보낸다
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.addNativeHeader("authorization", "Bearer " + issuer.issue(7L).value());
        accessor.setLeaveMutable(true);
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        // 2) 실행
        interceptor.preSend(msg, channel);

        // 3) 판정: 소문자 헤더도 인증된다
        assertThat(StompHeaderAccessor.wrap(msg).getUser().getName()).isEqualTo("7");
    }

    /** 빈 값, Bearer만, 다른 스킴, 위조 토큰은 모두 UNAUTHORIZED. */
    @ParameterizedTest
    @ValueSource(strings = {"", "Bearer ", "Basic abc", "Bearer not-a-jwt", "token-without-scheme"})
    void connectWithBadAuthorizationIsUnauthorized(String header) {
        // 1) 실행·판정: 빈 값, 토큰 없는 Bearer, 다른 scheme, JWT 아님, scheme 없음은 모두 UNAUTHORIZED
        assertThat(code(() -> interceptor.preSend(frame(StompCommand.CONNECT, null, header, null), channel)))
                .isEqualTo("UNAUTHORIZED");
    }

    /** 헤더가 없으면 UNAUTHORIZED. */
    @Test
    void connectWithoutAuthorizationIsUnauthorized() {
        // 1) 실행·판정: Authorization 헤더가 없으면 UNAUTHORIZED
        assertThat(code(() -> interceptor.preSend(frame(StompCommand.CONNECT, null, null, null), channel)))
                .isEqualTo("UNAUTHORIZED");
    }

    /** 만료된 토큰은 UNAUTHORIZED. */
    @Test
    void connectWithExpiredTokenIsUnauthorized() {
        // 1) 준비: 토큰 발급 후 1시간이 지나게 한다
        String token = issuer.issue(7L).value();
        clock.advance(Duration.ofHours(1));

        // 2) 실행·판정: 만료 토큰으로 CONNECT하면 UNAUTHORIZED
        assertThat(code(() -> interceptor.preSend(
                frame(StompCommand.CONNECT, null, "Bearer " + token, null), channel))).isEqualTo("UNAUTHORIZED");
    }

    /** 허용 목록의 개인 큐는 구독할 수 있다. */
    @ParameterizedTest
    @ValueSource(strings = {"/user/queue/pong", "/user/queue/errors"})
    void subscribeToAllowListedUserQueueIsAllowed(String destination) {
        // 1) 실행·판정: 허용 목록의 개인 큐 구독은 그대로 통과한다
        Message<byte[]> msg = frame(StompCommand.SUBSCRIBE, destination, null, USER);
        assertThat(interceptor.preSend(msg, channel)).isSameAs(msg);
    }

    /** destination 없는 SUBSCRIBE는 FORBIDDEN. */
    @Test
    void subscribeWithoutDestinationIsForbidden() {
        // 1) 실행·판정: 목적지 없는 SUBSCRIBE는 FORBIDDEN
        assertThat(code(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, null, USER), channel)))
                .isEqualTo("FORBIDDEN");
    }

    /** 허용 목록과 정확히 같지 않으면 FORBIDDEN(패턴 구독으로 남의 큐를 보는 공격 포함). */
    @ParameterizedTest
    @ValueSource(strings = {"/topic/boards/1", "/queue/pong-user123", "/app/ping", "/user/topic/x",
            // 결함 1: 접두사만 맞으면 통과하던 패턴 구독 (simple broker가 Ant 패턴·정규식으로 해석)
            "/user/queue/{x:.*)|(.*}", "/user/queue/*", "/user/queue/**", "/user/queue/pon?",
            // 허용 목록에 없는 개인 큐
            "/user/queue/other", "/user/queue/pong/extra", "/user/queue/", "/user/queue/pong ",
            "/user/1/queue/pong"})
    void subscribeOutsideAllowListIsForbidden(String destination) {
        // 1) 실행·판정: 허용 목록과 정확히 같지 않으면(패턴 포함) FORBIDDEN
        assertThat(code(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, destination, null, USER), channel)))
                .isEqualTo("FORBIDDEN");
    }

    /** 인증 안 된 세션의 SUBSCRIBE는 UNAUTHORIZED. */
    @Test
    void subscribeWithoutUserIsUnauthorized() {
        // 1) 실행·판정: 인증하지 않은 연결의 SUBSCRIBE는 UNAUTHORIZED
        assertThat(code(() -> interceptor.preSend(
                frame(StompCommand.SUBSCRIBE, "/user/queue/pong", null, null), channel))).isEqualTo("UNAUTHORIZED");
    }

    /** 인증된 세션은 /app/ping으로 보낼 수 있다. */
    @Test
    void sendToAppByAuthenticatedUserIsAllowed() {
        // 1) 실행·판정: 인증된 사용자의 /app 발행은 통과한다
        Message<byte[]> msg = frame(StompCommand.SEND, "/app/ping", null, USER);
        assertThat(interceptor.preSend(msg, channel)).isSameAs(msg);
    }

    /** 인증 안 된 세션의 SEND는 UNAUTHORIZED. */
    @Test
    void sendWithoutUserIsUnauthorized() {
        // 1) 실행·판정: 인증하지 않은 연결의 SEND는 UNAUTHORIZED
        assertThat(code(() -> interceptor.preSend(frame(StompCommand.SEND, "/app/ping", null, null), channel)))
                .isEqualTo("UNAUTHORIZED");
    }

    /** 브로커 destination 직접 발행과 /app 아래 패턴 문자는 FORBIDDEN. */
    @ParameterizedTest
    @ValueSource(strings = {"/topic/boards/1", "/queue/x", "/user/1/queue/pong",
            // 심층 방어: /app 아래라도 패턴 문자는 거부
            "/app/*", "/app/**", "/app/pin?", "/app/{x}"})
    void sendToBrokerDestinationIsForbidden(String destination) {
        // 1) 실행·판정: 브로커 목적지 직접 발행과 /app 아래 패턴은 FORBIDDEN
        assertThat(code(() -> interceptor.preSend(frame(StompCommand.SEND, destination, null, USER), channel)))
                .isEqualTo("FORBIDDEN");
    }

    /** 결함 2: 서버 전용 명령을 클라이언트가 보내면 거부한다(인증 여부와 상관없이). */
    @ParameterizedTest
    @EnumSource(value = StompCommand.class, names = {"MESSAGE", "RECEIPT", "ERROR", "CONNECTED"})
    void serverOnlyCommandsFromClientAreForbidden(StompCommand command) {
        // 1) 실행·판정: 서버 전용 명령은 인증 여부·목적지와 상관없이 FORBIDDEN(가짜 메시지 주입 차단)
        assertThat(code(() -> interceptor.preSend(frame(command, "/user/1/queue/pong", null, USER), channel)))
                .isEqualTo("FORBIDDEN");
        assertThat(code(() -> interceptor.preSend(frame(command, "/topic/boards/1", null, null), channel)))
                .isEqualTo("FORBIDDEN");
    }

    /** 나머지 클라이언트 명령은 인증된 세션이면 통과한다. */
    @ParameterizedTest
    @EnumSource(value = StompCommand.class, names = {"UNSUBSCRIBE", "ACK", "NACK", "BEGIN", "COMMIT", "ABORT"})
    void otherClientCommandsAreAllowedForAuthenticatedUser(StompCommand command) {
        // 1) 실행·판정: 나머지 클라이언트 명령은 인증된 사용자면 통과한다
        Message<byte[]> msg = frame(command, null, null, USER);
        assertThat(interceptor.preSend(msg, channel)).isSameAs(msg);
    }

    /** 나머지 클라이언트 명령도 인증이 필요하다. */
    @ParameterizedTest
    @EnumSource(value = StompCommand.class, names = {"UNSUBSCRIBE", "ACK", "NACK", "BEGIN", "COMMIT", "ABORT"})
    void otherClientCommandsRequireAuthentication(StompCommand command) {
        // 1) 실행·판정: 나머지 클라이언트 명령도 인증이 없으면 UNAUTHORIZED
        assertThat(code(() -> interceptor.preSend(frame(command, null, null, null), channel)))
                .isEqualTo("UNAUTHORIZED");
    }

    /** heartbeat는 명령이 없어도 통과한다. */
    @Test
    void heartbeatPassesThrough() {
        // 1) 준비: 명령이 없는 heartbeat 메시지를 만든다
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.HEARTBEAT);
        accessor.setSessionId("s1");
        accessor.setLeaveMutable(true);
        Message<byte[]> heartbeat = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        // 2) 실행·판정: heartbeat는 인증 없이 통과한다
        assertThat(interceptor.preSend(heartbeat, channel)).isSameAs(heartbeat);
    }

    /** DISCONNECT는 인증 전에도 통과한다. */
    @Test
    void disconnectPassesThrough() {
        // 1) 실행·판정: 인증 전 DISCONNECT도 통과한다
        Message<byte[]> msg = frame(StompCommand.DISCONNECT, null, null, null);
        assertThat(interceptor.preSend(msg, channel)).isSameAs(msg);
    }

    /** 감싸진 StompAuthException도 찾아 ERROR 프레임 message 헤더에 코드를 넣는다. */
    @Test
    void errorHandlerPutsCodeInMessageHeader() {
        // 1) 실행: 감싼 예외 안의 UNAUTHORIZED로 ERROR 프레임을 만든다
        StompAuthErrorHandler handler = new StompAuthErrorHandler();
        Message<byte[]> error = handler.handleClientMessageProcessingError(
                frame(StompCommand.CONNECT, null, null, null),
                new RuntimeException("wrapped",
                        new StompAuthException("UNAUTHORIZED")));

        // 2) 판정: cause 사슬에서 코드를 찾아 ERROR 프레임 message 헤더에 넣는다
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(error);
        assertThat(accessor.getCommand()).isEqualTo(StompCommand.ERROR);
        assertThat(accessor.getMessage()).isEqualTo("UNAUTHORIZED");
    }

    /** 알 수 없는 예외의 내부 메시지는 숨기고 INTERNAL_ERROR만 보낸다. */
    @Test
    void errorHandlerHidesUnknownErrors() {
        // 1) 실행: 인증 예외가 아닌 내부 오류(민감한 메시지 포함)로 ERROR 프레임을 만든다
        Message<byte[]> error = new StompAuthErrorHandler().handleClientMessageProcessingError(
                frame(StompCommand.SEND, "/app/ping", null, USER), new IllegalStateException("db password=..."));

        // 2) 판정: 보안상 메시지는 INTERNAL_ERROR로만 가린다
        assertThat(StompHeaderAccessor.wrap(error).getMessage()).isEqualTo("INTERNAL_ERROR");
    }
}
