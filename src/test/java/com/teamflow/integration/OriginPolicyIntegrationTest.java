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

    private static final String EVIL_ORIGIN = "http://evil.example";

    private final HttpClient http = HttpClient.newHttpClient();

    @ParameterizedTest
    @EnumSource(Transport.class)
    void stompConnectFailsFromDisallowedOrigin(Transport transport) {
        assertThatThrownBy(() -> connect(transport, EVIL_ORIGIN))
                .isInstanceOf(ExecutionException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            EVIL_ORIGIN,
            "http://localhost:5174",
            "https://localhost:5173",
            "http://localhost:5173.evil.example",
            "null"
    })
    void handshakeReturns403ForDisallowedOrigin(String origin) throws Exception {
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
        assertThat(status("GET", "/ws-sockjs/info", origin)).isEqualTo(403);
        assertThat(status("POST", "/ws-sockjs/000/abcdefgh/xhr", origin)).isEqualTo(403);
    }

    @Test
    void handshakeSucceedsForAllowedOrigin() throws Exception {
        openWebSocket("/ws", ALLOWED_ORIGIN).abort();
        openWebSocket("/ws-sockjs/000/abcdefgh/websocket", ALLOWED_ORIGIN).abort();
        assertThat(status("GET", "/ws-sockjs/info", ALLOWED_ORIGIN)).isEqualTo(200);
    }

    @Test
    void corsPreflightAllowsOnlyConfiguredOrigin() throws Exception {
        HttpResponse<Void> allowed = preflight(ALLOWED_ORIGIN);
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.headers().firstValue("Access-Control-Allow-Origin")).contains(ALLOWED_ORIGIN);

        HttpResponse<Void> denied = preflight(EVIL_ORIGIN);
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "", "   ", "http://*.example.com", "http://localhost:5173,*"})
    void applicationFailsToStartWithWildcardOrBlankOrigins(String origins) {
        assertThatThrownBy(() -> new SpringApplicationBuilder(TeamflowApplication.class)
                .profiles("test")
                .run("--server.port=0", "--teamflow.allowed-origins=" + origins)
                .close())
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("teamflow.allowed-origins");
    }

    private WebSocket openWebSocket(String path, String origin) {
        return http.newWebSocketBuilder()
                .header("Origin", origin)
                .buildAsync(URI.create("ws://localhost:" + port + path), new WebSocket.Listener() {
                })
                .orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .join();
    }

    private int status(String method, String path, String origin) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Origin", origin)
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private HttpResponse<Void> preflight(String origin) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/preflight-check"))
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Authorization,Content-Type")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding());
    }
}
