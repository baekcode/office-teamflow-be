package com.teamflow.global.error;

/** 서비스 계층에서 던지는 예외. GlobalExceptionHandler가 ErrorResponse로 바꾼다. */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    /** 오류 코드의 기본 메시지를 예외 메시지로 쓴다. */
    public BusinessException(ErrorCode errorCode) {
        // 1) 코드 보관: 예외 메시지는 기본 메시지로 두고, 응답 상태·코드는 errorCode로 정한다
        super(errorCode.defaultMessage());
        this.errorCode = errorCode;
    }

    /** 응답에 쓸 오류 코드. */
    public ErrorCode errorCode() {
        return errorCode;
    }
}
