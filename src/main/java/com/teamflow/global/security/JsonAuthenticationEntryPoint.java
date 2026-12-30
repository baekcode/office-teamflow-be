package com.teamflow.global.security;

import java.io.IOException;

import com.teamflow.global.error.ErrorCode;
import com.teamflow.global.error.ErrorResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

/** 토큰이 없거나 잘못됐을 때 401 UNAUTHORIZED JSON. */
public class JsonAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ErrorResponseWriter writer;

    /** JSON 작성기를 주입받는다. */
    public JsonAuthenticationEntryPoint(ErrorResponseWriter writer) {
        this.writer = writer;
    }

    /** 401 UNAUTHORIZED JSON을 쓴다. 표준대로 WWW-Authenticate: Bearer 헤더도 붙인다. */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        // 1) 인증 실패 응답: 표준대로 WWW-Authenticate: Bearer를 붙이고, 본문은 다른 REST 오류와 같은 JSON(UNAUTHORIZED)으로 보낸다
        response.setHeader("WWW-Authenticate", "Bearer");
        writer.write(response, ErrorCode.UNAUTHORIZED);
    }
}
