package com.teamflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 실제 HTTP로 인증 API를 부르는 도우미. 쿠키 저장소 없이 Cookie 헤더를 직접 넣는다. */
final class AuthApi {

    static final String COOKIE_NAME = "teamflow_refresh";
    static final String PASSWORD = "password-1234";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String base;

    AuthApi(int port) {
        this.base = "http://localhost:" + port;
    }

    /** HTTP 응답 요약: 상태 코드, JSON 본문(없으면 null), Set-Cookie 헤더, Retry-After 헤더(없으면 null). */
    record Response(int status, JsonNode body, String setCookie, String retryAfter) {

        /** 오류 응답 본문의 code 값. 본문이 없으면 null. */
        String code() {
            // 1) 코드 추출: 본문이 없는 응답(204 등)은 null, 있으면 오류 코드 필드를 돌려준다
            return body == null ? null : body.path("code").asText(null);
        }

        /** Set-Cookie의 refresh 토큰 값. */
        String refreshCookie() {
            // 1) 쿠키 값 추출: Set-Cookie가 refresh 쿠키인지 먼저 확인하고, `이름=` 뒤부터 첫 `;` 앞까지를 값으로 돌려준다
            assertThat(setCookie).as("Set-Cookie").startsWith(COOKIE_NAME + "=");
            return setCookie.substring(COOKIE_NAME.length() + 1, setCookie.indexOf(';'));
        }
    }

    /** 테스트끼리 겹치지 않는 새 이메일. */
    static String newEmail() {
        // 1) 이메일 생성: UUID를 넣어 테스트끼리·반복 실행끼리 겹치지 않게 한다
        return "qa-" + UUID.randomUUID() + "@example.com";
    }

    /** POST /api/auth/signup. */
    Response signup(String email, String password, String name) throws Exception {
        return post("/api/auth/signup", Map.of("email", email, "password", password, "name", name));
    }

    /** POST /api/auth/login. */
    Response login(String email, String password) throws Exception {
        return post("/api/auth/login", Map.of("email", email, "password", password));
    }

    /** 가입하고 로그인한 응답(200)을 돌려준다. */
    Response signupAndLogin(String email) throws Exception {
        // 1) 가입: 201이 아니면 이후 로그인이 의미 없으므로 바로 실패시킨다
        assertThat(signup(email, PASSWORD, "QA").status()).isEqualTo(201);

        // 2) 로그인: 200이어야 쿠키를 얻을 수 있고, 그 응답을 호출자에게 돌려준다
        Response login = login(email, PASSWORD);
        assertThat(login.status()).isEqualTo(200);
        return login;
    }

    /** POST /api/auth/refresh. cookie가 null이면 쿠키 없이 보내고, headers는 이름·값 쌍(예: Origin)이다. */
    Response refresh(String cookie, String... headers) throws Exception {
        return withCookie("/api/auth/refresh", cookie, headers);
    }

    /** POST /api/auth/logout. 인자 의미는 refresh와 같다. */
    Response logout(String cookie, String... headers) throws Exception {
        return withCookie("/api/auth/logout", cookie, headers);
    }

    /** GET /api/users/me. authorization이 null이면 헤더 없이 보낸다. */
    Response me(String authorization) throws Exception {
        // 1) 요청 구성: Authorization이 null이면 헤더 없는 요청을 만들어 "토큰 없음" 경우를 재현한다
        HttpRequest.Builder request = request("/api/users/me").GET();
        if (authorization != null) {
            request.header("Authorization", authorization);
        }

        // 2) 전송: 만든 요청을 보내 응답을 요약한다
        return send(request.build());
    }

    /** 객체를 JSON으로 직렬화해 POST한다. */
    Response post(String path, Object body) throws Exception {
        return postRaw(path, JSON.writeValueAsString(body));
    }

    /** 직렬화 없이 문자열 본문을 그대로 POST한다(깨진 JSON 재현용). */
    Response postRaw(String path, String body) throws Exception {
        // 1) 전송: JSON 헤더와 본문을 그대로 실어 POST한다. 본문을 검사하지 않아 깨진 JSON도 보낼 수 있다
        return send(request(path)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build());
    }

    /** 본문 없는 POST에 refresh 쿠키와 추가 헤더를 붙인다. */
    private Response withCookie(String path, String cookie, String... headers) throws Exception {
        // 1) 요청 구성: 본문 없는 POST에 쿠키(있을 때만)와 추가 헤더(Origin, Authorization 등)를 붙인다.
        //    java.net.http.HttpClient는 Origin 헤더를 그대로 보내므로 origin 정책 테스트에 쓸 수 있다
        HttpRequest.Builder request = request(path).POST(HttpRequest.BodyPublishers.noBody());
        if (cookie != null) {
            request.header("Cookie", COOKIE_NAME + "=" + cookie);
        }
        if (headers.length > 0) {
            request.headers(headers);
        }

        // 2) 전송: 만든 요청을 보내 응답을 요약한다
        return send(request.build());
    }

    /** 기본 URL과 타임아웃이 설정된 요청 빌더. */
    private HttpRequest.Builder request(String path) {
        // 1) 요청 기본값: 서버 주소와 20초 타임아웃(느린 해시·잠금 대기 3초를 넉넉히 기다림)을 가진 빌더를 만든다
        return HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(20));
    }

    /** 요청을 보내고 JSON 본문이 있으면 파싱한다. */
    private Response send(HttpRequest request) throws IOException, InterruptedException {
        // 1) 전송·요약: 응답을 문자열로 받아 JSON이면 파싱하고, 상태 코드와 Set-Cookie·Retry-After 헤더를 함께 묶는다
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        JsonNode body = response.body().startsWith("{") ? JSON.readTree(response.body()) : null;
        return new Response(response.statusCode(), body, response.headers().firstValue("Set-Cookie").orElse(null),
                response.headers().firstValue("Retry-After").orElse(null));
    }
}
