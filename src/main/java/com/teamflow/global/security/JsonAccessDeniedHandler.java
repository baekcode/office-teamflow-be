package com.teamflow.global.security;

import java.io.IOException;

import com.teamflow.global.error.ErrorCode;
import com.teamflow.global.error.ErrorResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

/** 인증은 됐지만 권한이 없을 때 403 FORBIDDEN JSON. */
public class JsonAccessDeniedHandler implements AccessDeniedHandler {

    private final ErrorResponseWriter writer;

    /** JSON 작성기를 주입받는다. */
    public JsonAccessDeniedHandler(ErrorResponseWriter writer) {
        this.writer = writer;
    }

    /** 403 FORBIDDEN JSON을 쓴다. */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        // 1) 권한 부족 응답: 빈 403 대신 다른 REST 오류와 같은 JSON(FORBIDDEN)으로 보낸다
        writer.write(response, ErrorCode.FORBIDDEN);
    }
}
