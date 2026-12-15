package com.teamflow.global.error;

import java.util.stream.Collectors;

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

    public static final String ERROR_DESTINATION = "/queue/errors";

    private static final Logger log = LoggerFactory.getLogger(StompExceptionHandler.class);

    @MessageExceptionHandler(MethodArgumentNotValidException.class)
    @SendToUser(destinations = ERROR_DESTINATION, broadcast = false)
    public ErrorMessage handleValidation(MethodArgumentNotValidException ex) {
        BindingResult result = ex.getBindingResult();
        String detail = result == null ? "invalid payload"
                : result.getFieldErrors().stream()
                        .map(e -> e.getField() + ": " + e.getDefaultMessage())
                        .collect(Collectors.joining(", "));
        return new ErrorMessage(StompErrorCode.VALIDATION_FAILED.name(), detail);
    }

    @MessageExceptionHandler(MessageConversionException.class)
    @SendToUser(destinations = ERROR_DESTINATION, broadcast = false)
    public ErrorMessage handleConversion(MessageConversionException ex) {
        return new ErrorMessage(StompErrorCode.INVALID_PAYLOAD.name(), "payload could not be parsed");
    }

    @MessageExceptionHandler(Exception.class)
    @SendToUser(destinations = ERROR_DESTINATION, broadcast = false)
    public ErrorMessage handleUnexpected(Exception ex) {
        log.error("Unhandled STOMP message error", ex);
        return new ErrorMessage(StompErrorCode.INTERNAL_ERROR.name(), "internal server error");
    }
}
