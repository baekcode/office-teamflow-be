package com.teamflow.global.security;

import org.springframework.messaging.MessagingException;

/**
 * STOMP 인증·권한 실패. {@link StompAuthErrorHandler}가 code를 ERROR 프레임의 message 헤더로 보낸다.
 */
public class StompAuthException extends MessagingException {

    public static final String UNAUTHORIZED = "UNAUTHORIZED";
    public static final String FORBIDDEN = "FORBIDDEN";

    private final String code;

    /** 코드(UNAUTHORIZED/FORBIDDEN)를 예외 메시지로도 쓴다. */
    public StompAuthException(String code) {
        super(code);
        this.code = code;
    }

    /** ERROR 프레임 message 헤더에 넣을 코드. */
    public String code() {
        return code;
    }
}
