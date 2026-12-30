package com.teamflow.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** teamflow.allowed-origins 검증(와일드카드·빈 값이면 기동 실패)을 단위와 컨텍스트 수준에서 확인한다. */
class TeamflowPropertiesTest {

    /** TeamflowProperties만 등록하는 최소 설정. */
    @Configuration
    @EnableConfigurationProperties(TeamflowProperties.class)
    static class PropsConfig {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropsConfig.class);

    /** 앞뒤 공백은 지우고 정확한 origin은 그대로 둔다. */
    @Test
    void trimsAndKeepsExactOrigins() {
        // 1) 실행: 앞뒤 공백이 있는 origin으로 만든다
        TeamflowProperties props = new TeamflowProperties(
                List.of(" http://localhost:5173 ", "https://app.example.com"));

        // 2) 판정: 공백만 지우고 값은 정확히 그대로 둔다
        assertThat(props.allowedOrigins())
                .containsExactly("http://localhost:5173", "https://app.example.com");
    }

    /** 설정이 없으면(null) 실패한다. */
    @Test
    void rejectsNull() {
        // 1) 실행·판정: 설정이 없으면(null) 거부한다
        assertThatThrownBy(() -> new TeamflowProperties(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 빈 목록, 공백뿐인 항목만 있으면 실패한다. */
    @Test
    void rejectsEmptyList() {
        // 1) 실행·판정: 빈 목록과 공백뿐인 항목은 모두 거부한다
        assertThatThrownBy(() -> new TeamflowProperties(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TeamflowProperties(Arrays.asList("", "  ")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 어느 위치든 * 가 들어 있으면 실패한다. */
    @ParameterizedTest
    @ValueSource(strings = {"*", "http://*.example.com", "https://example.com:*"})
    void rejectsWildcard(String origin) {
        // 1) 실행·판정: 와일드카드가 섞이면 정상 origin이 함께 있어도 거부하고 메시지에 *를 담는다
        assertThatThrownBy(() -> new TeamflowProperties(List.of("http://localhost:5173", origin)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("*");
    }

    /** 쉼표로 구분한 문자열이 목록으로 바인딩된다. */
    @Test
    void bindsCommaSeparatedProperty() {
        // 1) 실행·판정: 쉼표로 구분한 설정 값이 순서대로 목록으로 바인딩된다
        runner.withPropertyValues("teamflow.allowed-origins=http://localhost:5173,http://localhost:4173")
                .run(ctx -> assertThat(ctx.getBean(TeamflowProperties.class).allowedOrigins())
                        .containsExactly("http://localhost:5173", "http://localhost:4173"));
    }

    /** * 로 설정하면 컨텍스트가 뜨지 않는다. */
    @Test
    void contextFailsWhenWildcardConfigured() {
        // 1) 실행·판정: * 설정이면 컨텍스트 기동이 실패한다
        runner.withPropertyValues("teamflow.allowed-origins=*")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    /** 빈 값이면 컨텍스트가 뜨지 않는다. */
    @Test
    void contextFailsWhenBlank() {
        // 1) 실행·판정: 빈 값이면 기동이 실패한다
        runner.withPropertyValues("teamflow.allowed-origins=")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    /** 설정이 없으면 컨텍스트가 뜨지 않는다. */
    @Test
    void contextFailsWhenMissing() {
        // 1) 실행·판정: 키가 아예 없어도 기동이 실패한다
        runner.run(ctx -> assertThat(ctx).hasFailed());
    }
}
