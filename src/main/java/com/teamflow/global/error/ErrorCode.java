package com.teamflow.global.error;

import org.springframework.http.HttpStatus;

/** REST 오류 코드. 클라이언트는 message가 아니라 code로 분기한다. */
public enum ErrorCode {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다."),
    INVALID_PAYLOAD(HttpStatus.BAD_REQUEST, "요청 본문을 해석할 수 없습니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "세션이 만료되었습니다. 다시 로그인하세요."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다."),
    FORBIDDEN_ORIGIN(HttpStatus.FORBIDDEN, "허용되지 않은 origin입니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 경로가 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."),
    EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "이미 가입된 이메일입니다."),
    TEMPORARILY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "요청이 몰려 잠시 처리하지 못했습니다. 잠시 후 다시 시도해 주세요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.");

    private final HttpStatus status;
    private final String defaultMessage;

    /** HTTP 상태와 기본 메시지를 묶는다. */
    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    /** 응답 HTTP 상태. */
    public HttpStatus status() {
        return status;
    }

    /** 사람이 읽는 기본 설명. */
    public String defaultMessage() {
        return defaultMessage;
    }
}
