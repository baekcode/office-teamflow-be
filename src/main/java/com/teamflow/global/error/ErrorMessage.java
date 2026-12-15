package com.teamflow.global.error;

/**
 * STOMP /user/queue/errors 페이로드. README "STOMP > 0단계" 표와 1:1.
 */
public record ErrorMessage(String code, String message) {
}
