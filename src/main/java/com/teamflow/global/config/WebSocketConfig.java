package com.teamflow.global.config;

import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamflow.global.security.StompAuthChannelInterceptor;
import com.teamflow.global.security.StompAuthErrorHandler;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.converter.ByteArrayMessageConverter;
import org.springframework.messaging.converter.DefaultContentTypeResolver;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * STOMP 설정. 계약은 README "STOMP" 절을 따른다.
 * <ul>
 *   <li>/ws: 네이티브 WebSocket, /ws-sockjs: SockJS 폴백</li>
 *   <li>허용 origin: teamflow.allowed-origins (정확한 origin, 패턴/와일드카드 금지)</li>
 *   <li>app prefix /app, broker /topic·/queue, user prefix /user, heartbeat 10s/10s</li>
 *   <li>CONNECT JWT 인증과 SUBSCRIBE/SEND 권한은 {@link StompAuthChannelInterceptor}</li>
 *   <li>STOMP 페이로드는 타입 강제 변환을 끈 ObjectMapper로 읽는다({@link StrictJsonMapper}). REST에는 영향 없음</li>
 * </ul>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    public static final long HEARTBEAT_MS = 10_000L;

    private final TeamflowProperties properties;
    private final TaskScheduler heartbeatScheduler;
    private final StompAuthChannelInterceptor authInterceptor;
    private final ObjectMapper objectMapper;

    /** origin 설정, heartbeat 스케줄러, 인증 인터셉터, Boot ObjectMapper를 주입받는다. */
    public WebSocketConfig(TeamflowProperties properties,
                           @Qualifier(WebSocketSchedulerConfig.HEARTBEAT_SCHEDULER) TaskScheduler heartbeatScheduler,
                           StompAuthChannelInterceptor authInterceptor,
                           ObjectMapper objectMapper) {
        // 1) 의존성 보관
        this.properties = properties;
        this.heartbeatScheduler = heartbeatScheduler;
        this.authInterceptor = authInterceptor;
        this.objectMapper = objectMapper;
    }

    /**
     * /ws(네이티브)와 /ws-sockjs(SockJS)를 등록하고 허용 origin을 정확한 값으로만 지정한다.
     * 인증·권한 실패를 ERROR 프레임 코드로 바꾸는 오류 핸들러도 여기서 등록한다.
     */
    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // 1) 오류 처리기: 인증 실패를 ERROR 프레임(message 헤더에 코드)으로 바꿔 보내게 한다
        String[] origins = properties.allowedOriginsArray();
        registry.setErrorHandler(new StompAuthErrorHandler());

        // 2) 엔드포인트: 네이티브 /ws와 SockJS 폴백 /ws-sockjs 둘 다 설정의 허용 origin만 받는다(보안상 * 금지)
        registry.addEndpoint("/ws")
                .setAllowedOrigins(origins);
        registry.addEndpoint("/ws-sockjs")
                .setAllowedOrigins(origins)
                .withSockJS();
    }

    /** 메시지 prefix와 Simple Broker를 설정한다. heartbeat는 서버·클라이언트 모두 10초. */
    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // 1) 목적지 규칙: 클라이언트 SEND는 /app, 개인 큐는 /user, 브로커 구독은 /topic·/queue로 나눈다
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");

        // 2) 하트비트: 서버·클라이언트 10초 간격으로 끊긴 연결을 감지한다. 전용 스케줄러를 써야 simple broker가 하트비트를 보낸다
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[]{HEARTBEAT_MS, HEARTBEAT_MS})
                .setTaskScheduler(heartbeatScheduler);
    }

    /** 클라이언트가 보낸 모든 프레임이 컨트롤러·브로커에 닿기 전에 인증 인터셉터를 거치게 한다. */
    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        // 1) 인바운드 검사: 클라이언트가 보낸 모든 프레임은 먼저 인증·목적지 인터셉터를 거친다
        registration.interceptors(authInterceptor);
    }

    /**
     * 기본 변환기 구성(String, ByteArray, JSON)과 같되 JSON은 엄격한 ObjectMapper를 쓴다.
     * Spring Boot의 WebSocketMessageConverterConfiguration도 Boot ObjectMapper로 JSON 변환기를 넣는데,
     * 그쪽이 먼저 호출되면 그 변환기가 먼저 선택된다. 그래서 목록을 비우고 우리 변환기를 맨 앞에 둔다
     * (Boot 쪽이 나중에 호출돼도 뒤에 붙으므로 우리 변환기가 먼저 선택된다).
     */
    @Override
    public boolean configureMessageConverters(List<MessageConverter> messageConverters) {
        // 1) 엄격한 JSON 변환기: 기본 content-type을 JSON으로 두고 강제 변환을 끈 ObjectMapper를 쓴다
        DefaultContentTypeResolver resolver = new DefaultContentTypeResolver();
        resolver.setDefaultMimeType(MimeTypeUtils.APPLICATION_JSON);
        MappingJackson2MessageConverter json = new MappingJackson2MessageConverter();
        json.setObjectMapper(StrictJsonMapper.from(objectMapper));
        json.setContentTypeResolver(resolver);

        // 2) 변환기 목록 교체: Boot가 먼저 넣은 JSON 변환기(강제 변환 허용)가 선택되지 않도록 목록을 비우고 우리 것만 넣는다
        messageConverters.clear();
        messageConverters.add(new StringMessageConverter());
        messageConverters.add(new ByteArrayMessageConverter());
        messageConverters.add(json);
        return false;
    }
}
