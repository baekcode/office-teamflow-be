package com.teamflow.global.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * STOMP 설정. 계약은 README "STOMP > 연결" 표를 따른다.
 * <ul>
 *   <li>/ws: 네이티브 WebSocket, /ws-sockjs: SockJS 폴백</li>
 *   <li>허용 origin: teamflow.allowed-origins (정확한 origin, 패턴/와일드카드 금지)</li>
 *   <li>app prefix /app, broker /topic·/queue, user prefix /user, heartbeat 10s/10s</li>
 * </ul>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    public static final long HEARTBEAT_MS = 10_000L;

    private final TeamflowProperties properties;
    private final TaskScheduler heartbeatScheduler;

    public WebSocketConfig(TeamflowProperties properties,
                           @Qualifier(WebSocketSchedulerConfig.HEARTBEAT_SCHEDULER) TaskScheduler heartbeatScheduler) {
        this.properties = properties;
        this.heartbeatScheduler = heartbeatScheduler;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        String[] origins = properties.allowedOriginsArray();
        registry.addEndpoint("/ws")
                .setAllowedOrigins(origins);
        registry.addEndpoint("/ws-sockjs")
                .setAllowedOrigins(origins)
                .withSockJS();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[]{HEARTBEAT_MS, HEARTBEAT_MS})
                .setTaskScheduler(heartbeatScheduler);
    }
}
