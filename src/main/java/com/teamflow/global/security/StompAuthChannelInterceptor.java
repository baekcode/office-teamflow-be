package com.teamflow.global.security;

import java.security.Principal;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * clientInboundChannel 인터셉터. 클라이언트 입력은 허용 목록에 있는 것만 통과시킨다.
 * <ul>
 *   <li>명령: {@link #CLIENT_COMMANDS}와 heartbeat만 받는다. MESSAGE·RECEIPT·ERROR·CONNECTED 같은 서버 전용 명령은
 *       FORBIDDEN이다(클라이언트가 MESSAGE 프레임으로 브로커에 직접 발행하는 것을 막는다).</li>
 *   <li>CONNECT/STOMP: Authorization: Bearer 토큰을 HTTP와 같은 JwtDecoder로 검증하고 Principal(name=userId)을 세션에 붙인다.</li>
 *   <li>그 밖의 명령(DISCONNECT 제외)은 인증된 세션만 보낼 수 있다.</li>
 *   <li>SUBSCRIBE·SEND destination 규칙은 {@link StompDestinationPolicy}에 있다.</li>
 * </ul>
 * 토큰 만료는 CONNECT 때만 검사한다. 연결 중 만료돼도 끊지 않고, 재연결 때 새 토큰으로 다시 검사한다.
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    static final String AUTHORIZATION = "Authorization";
    static final String BEARER_PREFIX = "Bearer ";

    /** 클라이언트가 보낼 수 있는 STOMP 명령(STOMP 1.2 클라이언트 프레임). */
    static final Set<StompCommand> CLIENT_COMMANDS = EnumSet.of(
            StompCommand.CONNECT, StompCommand.STOMP, StompCommand.DISCONNECT,
            StompCommand.SUBSCRIBE, StompCommand.UNSUBSCRIBE, StompCommand.SEND,
            StompCommand.ACK, StompCommand.NACK,
            StompCommand.BEGIN, StompCommand.COMMIT, StompCommand.ABORT);

    private final JwtDecoder jwtDecoder;
    private final StompDestinationPolicy destinationPolicy;

    /** HTTP와 같은 JwtDecoder와 destination 허용 목록을 주입받는다. */
    public StompAuthChannelInterceptor(JwtDecoder jwtDecoder, StompDestinationPolicy destinationPolicy) {
        this.jwtDecoder = jwtDecoder;
        this.destinationPolicy = destinationPolicy;
    }

    /**
     * 프레임마다 명령과 destination을 검사한다. 실패하면 StompAuthException을 던지고, StompAuthErrorHandler가 ERROR 프레임으로 바꾼 뒤 Spring이 연결을 닫는다.
     */
    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        // 1) 명령 허용 목록: 명령이 없는 프레임은 heartbeat만 통과시킨다.
        //    보안: MESSAGE·RECEIPT·ERROR·CONNECTED는 서버 전용 명령이다. 클라이언트가 MESSAGE를 보내면 브로커를 거쳐 다른 사용자 큐로 가짜 메시지가 갈 수 있어 막는다
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        if (command == null) {
            if (accessor.getMessageType() == SimpMessageType.HEARTBEAT) {
                return message;
            }
            throw new StompAuthException(StompAuthException.FORBIDDEN);
        }
        if (!CLIENT_COMMANDS.contains(command)) {
            throw new StompAuthException(StompAuthException.FORBIDDEN);
        }

        // 2) 명령별 검사: CONNECT는 JWT 인증, SUBSCRIBE·SEND는 목적지 정책, DISCONNECT는 인증 전에도 허용,
        //    나머지(UNSUBSCRIBE, ACK, NACK, BEGIN, COMMIT, ABORT)는 인증만 확인한다
        switch (command) {
            case CONNECT, STOMP -> accessor.setUser(authenticate(accessor));
            case DISCONNECT -> {
            }
            case SUBSCRIBE -> {
                Principal user = requireUser(accessor);
                if (!destinationPolicy.canSubscribe(user, accessor.getDestination())) {
                    throw new StompAuthException(StompAuthException.FORBIDDEN);
                }
            }
            case SEND -> {
                Principal user = requireUser(accessor);
                if (!destinationPolicy.canSend(user, accessor.getDestination())) {
                    throw new StompAuthException(StompAuthException.FORBIDDEN);
                }
            }
            default -> requireUser(accessor);
        }
        return message;
    }

    /**
     * CONNECT의 Authorization 헤더에서 Bearer 토큰을 꺼내 검증하고 Principal(name=userId)을 만든다.
     * 헤더 이름은 대소문자 둘 다 받는다(클라이언트 라이브러리마다 다르다).
     */
    private Principal authenticate(StompHeaderAccessor accessor) {
        // 1) 헤더 추출: 라이브러리마다 헤더 이름 대소문자가 달라 둘 다 본다. Bearer 형식이 아니거나 비어 있으면 UNAUTHORIZED
        String header = accessor.getFirstNativeHeader(AUTHORIZATION);
        if (header == null) {
            header = accessor.getFirstNativeHeader(AUTHORIZATION.toLowerCase());
        }
        if (header == null || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            throw new StompAuthException(StompAuthException.UNAUTHORIZED);
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            throw new StompAuthException(StompAuthException.UNAUTHORIZED);
        }

        // 2) JWT 검증: 서명·만료·발급자를 확인하고 Principal 이름을 userId(sub)로 둔다.
        //    이 이름이 /user 개인 큐 라우팅에 쓰이므로 다른 값이 들어가면 안 된다
        try {
            Jwt jwt = jwtDecoder.decode(token);
            return new JwtAuthenticationToken(jwt, List.of(), jwt.getSubject());
        } catch (JwtException ex) {
            throw new StompAuthException(StompAuthException.UNAUTHORIZED);
        }
    }

    /** CONNECT 때 붙인 Principal을 꺼낸다. 없으면(인증 안 된 세션) UNAUTHORIZED. */
    private static Principal requireUser(StompHeaderAccessor accessor) {
        // 1) 인증 확인: CONNECT에서 Principal을 받지 못한 연결은 SUBSCRIBE·SEND 등을 할 수 없다
        Principal user = accessor.getUser();
        if (user == null) {
            throw new StompAuthException(StompAuthException.UNAUTHORIZED);
        }
        return user;
    }
}
