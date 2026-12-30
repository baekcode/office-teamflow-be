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
        // 1) 바인딩 즉시 검증: 잘못된 origin 설정이면 기동 단계에서 실패시킨다
        allowedOrigins = validateOrigins(allowedOrigins);
    }

    /**
     * 공백을 지우고 빈 항목을 버린 뒤 검사한다. 하나라도 규칙에 어긋나면 예외를 던져 기동을 막는다.
     * 와일드카드와 끝 슬래시를 막는 이유: CORS·WebSocket origin 비교는 정확한 문자열 일치라서다.
     */
    static List<String> validateOrigins(List<String> origins) {
        // 1) 누락 확인: 설정이 아예 없으면 CORS를 열 수 없으므로 기동을 막는다
        if (origins == null) {
            throw new IllegalArgumentException("teamflow.allowed-origins must be configured");
        }

        // 2) 정리: 앞뒤 공백을 지우고 빈 항목은 버린다(쉼표 구분 값의 흔한 실수)
        List<String> cleaned = origins.stream()
                .map(o -> o == null ? "" : o.trim())
                .filter(o -> !o.isEmpty())
                .toList();
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("teamflow.allowed-origins must contain at least one origin");
        }

        // 3) 형식 검사: 보안상 와일드카드 *는 금지하고, scheme 포함·끝 슬래시 없음 형태만 받는다.
        //    브라우저가 보내는 Origin 헤더와 문자열로 정확히 비교하기 때문이다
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

    /** Spring API(setAllowedOrigins 등)가 배열을 받아서 변환해 준다. */
    public String[] allowedOriginsArray() {
        // 1) 배열 변환: 배열을 받는 Spring API(WebSocket setAllowedOrigins 등)에 그대로 넘기기 위해서다
        return allowedOrigins.toArray(String[]::new);
    }
}
