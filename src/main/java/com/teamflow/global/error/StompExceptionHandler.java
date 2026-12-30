package com.teamflow.global.error;

import java.util.stream.Collectors;

import com.teamflow.global.security.StompDestinationPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ControllerAdvice;

/**
 * 모든 @MessageMapping 처리 중 발생한 예외를 보낸 세션의 /user/queue/errors로 돌려준다.
 */
@ControllerAdvice
public class StompExceptionHandler {

    public static final String ERROR_DESTINATION = StompDestinationPolicy.ERRORS_QUEUE;

    private static final Logger log = LoggerFactory.getLogger(StompExceptionHandler.class);

    /** @Valid 검증 실패. 어떤 필드가 왜 틀렸는지 "필드: 메시지" 형식으로 VALIDATION_FAILED에 담는다. */
    @MessageExceptionHandler(MethodArgumentNotValidException.class)
    @SendToUser(destinations = ERROR_DESTINATION, broadcast = false)
    public ErrorMessage handleValidation(MethodArgumentNotValidException ex) {
        // 1) 검증 오류 요약: 필드별 메시지를 한 줄로 묶어 보낸 사람의 /user/queue/errors로만 돌려준다
        BindingResult result = ex.getBindingResult();
        String detail = result == null ? "invalid payload"
                : result.getFieldErrors().stream()
                        .map(e -> e.getField() + ": " + e.getDefaultMessage())
                        .collect(Collectors.joining(", "));
        return new ErrorMessage(StompErrorCode.VALIDATION_FAILED.name(), detail);
    }

    /** JSON이 깨졌거나 타입이 맞지 않는 페이로드("5"를 숫자 자리에 보낸 경우 등). INVALID_PAYLOAD. */
    @MessageExceptionHandler(MessageConversionException.class)
    @SendToUser(destinations = ERROR_DESTINATION, broadcast = false)
    public ErrorMessage handleConversion(MessageConversionException ex) {
        // 1) 변환 실패 응답: 파서 메시지는 내부 구조가 드러나므로 고정 문구로만 알린다
        return new ErrorMessage(StompErrorCode.INVALID_PAYLOAD.name(), "payload could not be parsed");
    }

    /** 그 밖의 처리 오류. 내부 정보는 서버 로그에만 남기고 클라이언트에는 INTERNAL_ERROR만 보낸다. */
    @MessageExceptionHandler(Exception.class)
    @SendToUser(destinations = ERROR_DESTINATION, broadcast = false)
    public ErrorMessage handleUnexpected(Exception ex) {
        // 1) 기록과 응답: 원인은 서버 로그에만 남기고, 클라이언트에는 INTERNAL_ERROR와 고정 문구만 보낸다
        log.error("Unhandled STOMP message error", ex);
        return new ErrorMessage(StompErrorCode.INTERNAL_ERROR.name(), "internal server error");
    }
}
