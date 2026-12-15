package com.teamflow.realtime.dto;

/** /user/queue/pong 페이로드. README "STOMP > 0단계: ping/pong" 표와 1:1. */
public record PongResponse(String nonce, long clientTime, long serverTime) {
}
