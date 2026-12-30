package com.teamflow.global.error;

import java.util.List;

/**
 * REST 오류 응답. fieldErrors는 VALIDATION_FAILED일 때만 값이 있고, 그 밖에는 null이다.
 */
public record ErrorResponse(String code, String message, List<FieldError> fieldErrors) {

    /** 검증에 실패한 요청 필드 하나. */
    public record FieldError(String field, String message) {
    }

    /** 오류 코드의 기본 메시지로 응답을 만든다. */
    public static ErrorResponse of(ErrorCode code) {
        return new ErrorResponse(code.name(), code.defaultMessage(), null);
    }

    /** 메시지를 직접 지정해 응답을 만든다. */
    public static ErrorResponse of(ErrorCode code, String message) {
        return new ErrorResponse(code.name(), message, null);
    }

    /** 400 VALIDATION_FAILED 응답. 실패한 필드 목록을 함께 담는다. */
    public static ErrorResponse validation(List<FieldError> fieldErrors) {
        // 1) 검증 실패 응답: 코드와 기본 메시지는 VALIDATION_FAILED로 고정하고 실패한 필드 목록만 채운다
        return new ErrorResponse(ErrorCode.VALIDATION_FAILED.name(),
                ErrorCode.VALIDATION_FAILED.defaultMessage(), fieldErrors);
    }
}
