package com.teamflow.global.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * teamflow.* 설정.
 *
 * @param allowedOrigins CORS와 WebSocket 핸드셰이크에서 허용할 정확한 origin 목록(쉼표 구분).
 *                       비어 있거나 '*'가 들어 있으면 기동에 실패한다.
 */
@ConfigurationProperties(prefix = "teamflow")
public record TeamflowProperties(List<String> allowedOrigins) {

    public TeamflowProperties {
        allowedOrigins = validateOrigins(allowedOrigins);
    }

    static List<String> validateOrigins(List<String> origins) {
        if (origins == null) {
            throw new IllegalArgumentException("teamflow.allowed-origins must be configured");
        }
        List<String> cleaned = origins.stream()
                .map(o -> o == null ? "" : o.trim())
                .filter(o -> !o.isEmpty())
                .toList();
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("teamflow.allowed-origins must contain at least one origin");
        }
        for (String origin : cleaned) {
            if (origin.contains("*")) {
                throw new IllegalArgumentException(
                        "teamflow.allowed-origins must not contain wildcard '*': " + origin);
            }
            if (!origin.startsWith("http://") && !origin.startsWith("https://")) {
                throw new IllegalArgumentException(
                        "teamflow.allowed-origins entries must start with http:// or https://: " + origin);
            }
            if (origin.endsWith("/")) {
                throw new IllegalArgumentException(
                        "teamflow.allowed-origins entries must not end with '/': " + origin);
            }
        }
        return cleaned;
    }

    public String[] allowedOriginsArray() {
        return allowedOrigins.toArray(String[]::new);
    }
}
