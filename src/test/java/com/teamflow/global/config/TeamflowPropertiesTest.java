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

class TeamflowPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(TeamflowProperties.class)
    static class PropsConfig {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropsConfig.class);

    @Test
    void trimsAndKeepsExactOrigins() {
        TeamflowProperties props = new TeamflowProperties(
                List.of(" http://localhost:5173 ", "https://app.example.com"));
        assertThat(props.allowedOrigins())
                .containsExactly("http://localhost:5173", "https://app.example.com");
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> new TeamflowProperties(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsEmptyList() {
        assertThatThrownBy(() -> new TeamflowProperties(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TeamflowProperties(Arrays.asList("", "  ")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "http://*.example.com", "https://example.com:*"})
    void rejectsWildcard(String origin) {
        assertThatThrownBy(() -> new TeamflowProperties(List.of("http://localhost:5173", origin)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("*");
    }

    @Test
    void bindsCommaSeparatedProperty() {
        runner.withPropertyValues("teamflow.allowed-origins=http://localhost:5173,http://localhost:4173")
                .run(ctx -> assertThat(ctx.getBean(TeamflowProperties.class).allowedOrigins())
                        .containsExactly("http://localhost:5173", "http://localhost:4173"));
    }

    @Test
    void contextFailsWhenWildcardConfigured() {
        runner.withPropertyValues("teamflow.allowed-origins=*")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void contextFailsWhenBlank() {
        runner.withPropertyValues("teamflow.allowed-origins=")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void contextFailsWhenMissing() {
        runner.run(ctx -> assertThat(ctx).hasFailed());
    }
}
