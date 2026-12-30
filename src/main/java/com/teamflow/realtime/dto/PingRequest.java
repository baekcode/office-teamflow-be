package com.teamflow.realtime.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * /app/ping 페이로드. README "STOMP" 표와 1:1.
 * clientTime은 없거나 null이면 VALIDATION_FAILED가 되도록 래퍼 타입 + @NotNull로 받는다.
 * 타입이 다른 값("5", 숫자 nonce)은 엄격한 STOMP ObjectMapper가 INVALID_PAYLOAD로 거부한다.
 */
public record PingRequest(
        @NotBlank @Size(max = 64) String nonce,
        @NotNull Long clientTime
) {
}
