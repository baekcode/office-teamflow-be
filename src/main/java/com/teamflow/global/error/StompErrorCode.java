package com.teamflow.global.error;

/** STOMP /user/queue/errors로 보내는 ErrorMessage.code 값. */
public enum StompErrorCode {
    /** Bean Validation 실패 (예: nonce 비어 있음) */
    VALIDATION_FAILED,
    /** 페이로드를 JSON → DTO로 변환하지 못함 */
    INVALID_PAYLOAD,
    /** 그 밖의 서버 처리 오류 */
    INTERNAL_ERROR
}
