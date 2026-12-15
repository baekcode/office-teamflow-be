package com.teamflow.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * STOMP heartbeat 전용 스케줄러. WebSocketConfig와 분리해 순환 참조를 피한다.
 */
@Configuration
public class WebSocketSchedulerConfig {

    public static final String HEARTBEAT_SCHEDULER = "stompHeartbeatScheduler";

    @Bean(name = HEARTBEAT_SCHEDULER)
    public ThreadPoolTaskScheduler stompHeartbeatScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("stomp-heartbeat-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
