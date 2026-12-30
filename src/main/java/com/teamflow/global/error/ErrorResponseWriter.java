package com.teamflow.global.error;

import java.io.IOException;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/** 서블릿 필터·Security 핸들러처럼 컨트롤러 밖에서 ErrorResponse JSON을 쓸 때 사용한다. */
@Component
public class ErrorResponseWriter {

    private final ObjectMapper objectMapper;

    /** REST와 같은 JSON 형식을 쓰도록 Boot ObjectMapper를 주입받는다. */
    public ErrorResponseWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 응답에 상태 코드와 ErrorResponse JSON을 쓴다. 이미 응답이 시작됐으면 아무것도 하지 않는다. */
    public void write(HttpServletResponse response, ErrorCode code) throws IOException {
        // 1) 커밋 확인: 이미 응답이 나가기 시작했으면 상태를 바꿀 수 없으므로 아무것도 하지 않는다
        if (response.isCommitted()) {
            return;
        }

        // 2) JSON 오류 본문: 필터 단계(컨트롤러 밖)에서도 REST와 같은 ErrorResponse 형식으로 응답한다
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getOutputStream(), ErrorResponse.of(code));
    }
}
