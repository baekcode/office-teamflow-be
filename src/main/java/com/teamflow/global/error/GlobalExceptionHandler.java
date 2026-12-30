package com.teamflow.global.error;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * REST 컨트롤러에서 난 예외를 ErrorResponse(code, message, fieldErrors) JSON으로 바꾼다.
 * 처리하지 못한 예외도 500 INTERNAL_ERROR로 감싸 내부 정보(스택, SQL)가 응답에 새지 않게 한다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    /** 잠금 초과 응답의 Retry-After(초). */
    static final String RETRY_AFTER_SECONDS = "1";

    /** 서비스가 던진 BusinessException을 그 오류 코드의 상태와 메시지로 응답한다. */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusiness(BusinessException ex) {
        // 1) 업무 오류 응답: 서비스가 고른 오류 코드의 상태와 기본 메시지를 그대로 쓴다
        return toResponse(ex.errorCode());
    }

    /** @Valid 검증 실패. 실패한 필드마다 FieldError를 담아 400 VALIDATION_FAILED로 응답한다. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        // 1) 필드 오류 수집: 클라이언트가 입력란마다 표시할 수 있게 필드 이름과 메시지만 담는다
        List<ErrorResponse.FieldError> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> new ErrorResponse.FieldError(e.getField(), e.getDefaultMessage()))
                .toList();

        // 2) 응답: 400 VALIDATION_FAILED
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status())
                .body(ErrorResponse.validation(fieldErrors));
    }

    /** JSON이 깨졌거나 Content-Type이 맞지 않아 본문을 읽지 못한 경우. 400 INVALID_PAYLOAD. */
    @ExceptionHandler({HttpMessageNotReadableException.class, HttpMediaTypeNotSupportedException.class})
    public ResponseEntity<ErrorResponse> handleUnreadable(Exception ex) {
        // 1) 본문 해석 실패 응답: 파서 메시지는 내부 구조가 드러나므로 빼고 INVALID_PAYLOAD만 보낸다
        return toResponse(ErrorCode.INVALID_PAYLOAD);
    }

    /** 지원하지 않는 HTTP 메서드. 405 METHOD_NOT_ALLOWED. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethod(HttpRequestMethodNotSupportedException ex) {
        // 1) 메서드 오류 응답: 405 METHOD_NOT_ALLOWED
        return toResponse(ErrorCode.METHOD_NOT_ALLOWED);
    }

    /** 없는 경로. 아래 Exception 처리기에 잡혀 500이 되지 않도록 404 NOT_FOUND로 따로 처리한다. */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(NoResourceFoundException ex) {
        // 1) 없는 경로 응답: 404 NOT_FOUND
        return toResponse(ErrorCode.NOT_FOUND);
    }

    /**
     * 행 잠금 대기 상한(3초) 초과. 서버 고장이 아니라 일시적 혼잡이므로 503 TEMPORARILY_UNAVAILABLE과 Retry-After로 응답한다.
     * CannotAcquireLockException 등 하위 예외도 여기로 온다. 트랜잭션은 롤백돼 데이터는 바뀌지 않는다.
     */
    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleLockTimeout(PessimisticLockingFailureException ex) {
        // 1) 기록: 혼잡 신호라 WARN 한 줄만 남기고, 스택은 DEBUG에서만 본다
        log.warn("Lock wait timed out: {}", ex.getClass().getSimpleName());
        log.debug("Lock wait timeout detail", ex);

        // 2) 응답: SQL·예외 메시지 같은 내부 정보는 빼고 코드와 기본 메시지만 보낸다. 클라이언트는 1초 뒤 다시 시도한다
        return ResponseEntity.status(ErrorCode.TEMPORARILY_UNAVAILABLE.status())
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(ErrorResponse.of(ErrorCode.TEMPORARILY_UNAVAILABLE));
    }

    /** 그 밖의 모든 예외. 서버 로그에만 자세히 남기고 응답은 500 INTERNAL_ERROR로만 보낸다. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        // 1) 기록과 응답: 원인은 서버 로그(ERROR, 스택 포함)에만 남기고, 보안상 응답에는 500 코드와 기본 메시지만 보낸다
        log.error("Unhandled REST error", ex);
        return toResponse(ErrorCode.INTERNAL_ERROR);
    }

    /** 오류 코드 하나로 응답을 만든다. */
    private ResponseEntity<ErrorResponse> toResponse(ErrorCode code) {
        return ResponseEntity.status(code.status()).body(ErrorResponse.of(code));
    }
}
