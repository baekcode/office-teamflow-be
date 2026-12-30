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

    /** heartbeat 전송·만료 확인용 스레드 1개짜리 스케줄러. */
    @Bean(name = HEARTBEAT_SCHEDULER)
    public ThreadPoolTaskScheduler stompHeartbeatScheduler() {
        // 1) 하트비트 스케줄러: 하트비트 전송만 하므로 스레드 하나로 충분하다.
        //    취소된 작업은 큐에서 바로 지워 연결이 많이 끊겨도 메모리가 쌓이지 않게 한다
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("stomp-heartbeat-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
