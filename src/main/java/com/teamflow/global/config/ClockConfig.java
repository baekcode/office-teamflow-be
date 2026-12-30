package com.teamflow.global.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 현재 시각을 주는 Clock 빈. 코드가 Instant.now() 대신 Clock을 쓰게 해서 테스트에서 시간을 고정하거나 앞당길 수 있게 한다. */
@Configuration
public class ClockConfig {

    /** UTC 기준 시스템 시계. */
    @Bean
    public Clock clock() {
        // 1) 시스템 시계: 서버 시각은 UTC로 통일하고, 테스트에서는 이 빈을 바꿔 시간을 조작한다
        return Clock.systemUTC();
    }
}
