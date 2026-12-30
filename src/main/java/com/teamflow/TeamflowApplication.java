package com.teamflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * office-teamflow 백엔드 진입점.
 * @ConfigurationPropertiesScan으로 teamflow.* 설정 record(TeamflowProperties, JwtProperties, AuthProperties)를 자동 등록한다.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class TeamflowApplication {

    /** 스프링 애플리케이션을 기동한다. */
    public static void main(String[] args) {
        SpringApplication.run(TeamflowApplication.class, args);
    }
}
