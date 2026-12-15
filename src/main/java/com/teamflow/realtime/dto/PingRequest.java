package com.teamflow.realtime.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** /app/ping 페이로드. README "STOMP > 0단계: ping/pong" 표와 1:1. */
public record PingRequest(
        @NotBlank @Size(max = 64) String nonce,
        long clientTime
) {
}
