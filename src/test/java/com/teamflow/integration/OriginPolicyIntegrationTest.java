package com.teamflow.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import com.teamflow.TeamflowApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** 허용 origin(teamflow.allowed-origins) 밖의 요청은 WebSocket, SockJS, CORS 모두에서 거부된다. */
class OriginPolicyIntegrationTest extends StompIntegrationTestSupport {

    /** 허용 목록에 없는 공격자 origin. */
    private static final String EVIL_ORIGIN = "http://evil.example";

    private final HttpClient http = HttpClient.newHttpClient();

    /**
     * 허용되지 않은 origin의 STOMP 접속이 세 가지 전송 방식 모두에서 실패하는지 확인한다.
     * 유효한 토큰을 가졌더라도 다른 사이트 페이지에서 소켓을 열 수 없어야 한다(CSWSH 방지).
     */
    @ParameterizedTest
    @EnumSource(Transport.class)
    void stompConnectFailsFromDisallowedOrigin(Transport transport) {
        // 1) 실행·판정: 유효한 토큰으로도 비허용 origin의 CONNECT는 연결 단계에서 실패해야 한다
        assertThatThrownBy(() -> connect(transport, EVIL_ORIGIN))
                .isInstanceOf(ExecutionException.class);
    }

    /**
     * 허용 목록 밖 origin의 핸드셰이크·SockJS HTTP 요청이 403인지 확인한다.
     * 포트·스킴이 다른 origin, 접두사만 같은 origin(...5173.evil.example), "null" origin 같은
     * 느슨한 비교로 통과시키는 결함을 막는다.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            EVIL_ORIGIN,
            "http://localhost:5174",
            "https://localhost:5173",
            "http://localhost:5173.evil.example",
            "null"
    })
    void handshakeReturns403ForDisallowedOrigin(String origin) throws Exception {
        // 1) 순수 WebSocket과 SockJS WebSocket 핸드셰이크: 둘 다 403으로 거부돼야 한다
        assertThatThrownBy(() -> openWebSocket("/ws", origin))
                .isInstanceOf(CompletionException.class)
                .cause()
                .isInstanceOfSatisfying(WebSocketHandshakeException.class,
                        e -> assertThat(e.getResponse().statusCode()).isEqualTo(403));
        assertThatThrownBy(() -> openWebSocket("/ws-sockjs/000/abcdefgh/websocket", origin))
                .isInstanceOf(CompletionException.class)
                .cause()
                .isInstanceOfSatisfying(WebSocketHandshakeException.class,
                        e -> assertThat(e.getResponse().statusCode()).isEqualTo(403));

        // 2) SockJS HTTP 요청(info, XHR 폴백): 같은 origin 정책이 HTTP 경로에도 적용된다
        assertThat(status("GET", "/ws-sockjs/info", origin)).isEqualTo(403);
        assertThat(status("POST", "/ws-sockjs/000/abcdefgh/xhr", origin)).isEqualTo(403);
    }

    /** 허용된 origin은 핸드셰이크와 info 요청이 성공하는지 확인한다. 위 거부 테스트가 "전부 거부"라서 통과한 것이 아님을 보여준다. */
    @Test
    void handshakeSucceedsForAllowedOrigin() throws Exception {
        // 1) 핸드셰이크: 허용 origin이면 순수 WebSocket과 SockJS WebSocket 모두 열린다(열린 연결은 바로 닫는다)
        openWebSocket("/ws", ALLOWED_ORIGIN).abort();
        openWebSocket("/ws-sockjs/000/abcdefgh/websocket", ALLOWED_ORIGIN).abort();

        // 2) info 요청: 허용 origin이면 200이다
        assertThat(status("GET", "/ws-sockjs/info", ALLOWED_ORIGIN)).isEqualTo(200);
    }

    /** CORS 사전 요청이 허용 origin에만 허용 헤더(자격증명 포함)를 주고, 그 밖은 403인지 확인한다. */
    @Test
    void corsPreflightAllowsOnlyConfiguredOrigin() throws Exception {
        // 1) 허용 origin: 200이고 허용 origin과 자격증명 허용 헤더가 응답에 실린다
        HttpResponse<Void> allowed = preflight(ALLOWED_ORIGIN);
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.headers().firstValue("Access-Control-Allow-Origin")).contains(ALLOWED_ORIGIN);
        assertThat(allowed.headers().firstValue("Access-Control-Allow-Credentials")).contains("true");


        // 2) 비허용 origin: 403이고 Allow-Origin 헤더가 없어야 한다
        HttpResponse<Void> denied = preflight(EVIL_ORIGIN);
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    /**
     * 허용 origin 설정이 와일드카드(*)이거나 비어 있으면 앱이 기동에 실패하는지 확인한다.
     * 설정 실수로 모든 origin이 열리는 결함을 막는다. 다른 컨텍스트의 DB를 건드리지 않도록 별도 DB URL을 쓴다.
     */
    @ParameterizedTest
    @ValueSource(strings = {"*", "", "   ", "http://*.example.com", "http://localhost:5173,*"})
    void applicationFailsToStartWithWildcardOrBlankOrigins(String origins) {
        // 1) 기동 시도·판정: 잘못된 origin 설정으로 앱을 올리면 teamflow.allowed-origins를 언급하는 IllegalArgumentException으로 실패해야 한다.
        //    다른 컨텍스트의 DB를 건드리지 않도록 별도 H2 URL을 쓴다
        assertThatThrownBy(() -> new SpringApplicationBuilder(TeamflowApplication.class)
                .profiles("test")
                .run("--server.port=0", "--teamflow.allowed-origins=" + origins,
                        "--spring.datasource.url=jdbc:h2:mem:origin-startup")
                .close())
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("teamflow.allowed-origins");
    }

    /** 지정 origin으로 순수 WebSocket 핸드셰이크를 시도한다. 거부되면 CompletionException이 난다. */
    private WebSocket openWebSocket(String path, String origin) {
        // 1) 핸드셰이크 시도: Origin 헤더를 직접 지정해 연결하고, 거부되면 예외가 나도록 join한다
        return http.newWebSocketBuilder()
                .header("Origin", origin)
                .buildAsync(URI.create("ws://localhost:" + port + path), new WebSocket.Listener() {
                })
                .orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .join();
    }

    /** 지정 origin 헤더를 달아 요청하고 상태 코드만 돌려준다. */
    private int status(String method, String path, String origin) throws Exception {
        // 1) 요청·상태 코드: Origin을 단 요청을 보내 본문은 버리고 상태 코드만 돌려준다
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Origin", origin)
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** 브라우저가 보내는 형태의 CORS 사전 요청(OPTIONS)을 보낸다. */
    private HttpResponse<Void> preflight(String origin) throws Exception {
        // 1) 사전 요청 구성: 브라우저가 보내는 형태(OPTIONS + Access-Control-Request-* 헤더)를 재현해 보낸다
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/preflight-check"))
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Authorization,Content-Type")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding());
    }
}
