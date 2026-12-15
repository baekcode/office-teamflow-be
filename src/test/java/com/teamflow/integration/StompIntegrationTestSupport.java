package com.teamflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.UserDestinationMessageHandler;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.springframework.web.socket.sockjs.client.RestTemplateXhrTransport;
import org.springframework.web.socket.sockjs.client.SockJsClient;
import org.springframework.web.socket.sockjs.client.WebSocketTransport;

/**
 * 실제 STOMP 클라이언트로 서버에 붙는 통합 테스트 공통 코드.
 * 페이로드는 원본 바이트로 주고받아, 서버가 내보내는 JSON 필드와 깨진 JSON 입력을 그대로 검증한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
abstract class StompIntegrationTestSupport {

    static final String ALLOWED_ORIGIN = "http://localhost:5173";
    static final long TIMEOUT_SECONDS = 5;
    static final ObjectMapper JSON = new ObjectMapper();

    enum Transport { NATIVE, SOCKJS_WEBSOCKET, SOCKJS_XHR }

    @LocalServerPort
    int port;

    @Autowired
    @Qualifier("clientInboundChannel")
    ExecutorSubscribableChannel clientInboundChannel;

    private final Set<String> registeredSubscriptions = ConcurrentHashMap.newKeySet();
    private final Map<String, CountDownLatch> subscriptionLatches = new ConcurrentHashMap<>();
    private final List<WebSocketStompClient> clients = new ArrayList<>();
    private final List<SockJsClient> sockJsClients = new ArrayList<>();
    private final List<StompSession> sessions = new ArrayList<>();
    private ThreadPoolTaskScheduler clientScheduler;

    /**
     * SUBSCRIBE는 inbound 스레드 풀에서 비동기로 처리되고 simple broker는 SUBSCRIBE에 RECEIPT를 주지 않는다.
     * 구독 등록 전에 SEND가 처리되면 응답이 유실되므로, /user 구독이 브로커에 등록된 시점을 서버에서 관찰한다.
     */
    private final ExecutorChannelInterceptor subscriptionProbe = new ExecutorChannelInterceptor() {
        @Override
        public void afterMessageHandled(Message<?> message, MessageChannel channel,
                                        MessageHandler handler, Exception ex) {
            if (handler instanceof UserDestinationMessageHandler
                    && SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == SimpMessageType.SUBSCRIBE) {
                String destination = SimpMessageHeaderAccessor.getDestination(message.getHeaders());
                String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(message.getHeaders());
                String sessionId = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
                if (registeredSubscriptions.add(sessionId + "|" + subscriptionId)) {
                    latch(destination).countDown();
                }
            }
        }
    };

    @BeforeEach
    void setUpClientSupport() {
        clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setThreadNamePrefix("test-stomp-client-");
        clientScheduler.initialize();
        clientInboundChannel.addInterceptor(subscriptionProbe);
    }

    @AfterEach
    void tearDownClients() {
        for (StompSession session : sessions) {
            if (session.isConnected()) {
                session.disconnect();
            }
        }
        clients.forEach(WebSocketStompClient::stop);
        sockJsClients.forEach(SockJsClient::stop);
        clientScheduler.shutdown();
        clientInboundChannel.removeInterceptor(subscriptionProbe);
    }

    String url(Transport transport) {
        return transport == Transport.NATIVE
                ? "ws://localhost:" + port + "/ws"
                : "http://localhost:" + port + "/ws-sockjs";
    }

    WebSocketStompClient newClient(Transport transport) {
        WebSocketStompClient client = switch (transport) {
            case NATIVE -> new WebSocketStompClient(new StandardWebSocketClient());
            case SOCKJS_WEBSOCKET -> new WebSocketStompClient(
                    sockJs(new WebSocketTransport(new StandardWebSocketClient())));
            case SOCKJS_XHR -> new WebSocketStompClient(sockJs(xhrTransport()));
        };
        client.setMessageConverter(new SimpleMessageConverter());
        client.setTaskScheduler(clientScheduler);
        clients.add(client);
        return client;
    }

    private SockJsClient sockJs(org.springframework.web.socket.sockjs.client.Transport transport) {
        SockJsClient sockJsClient = new SockJsClient(List.of(transport));
        sockJsClient.setInfoReceiver(xhrTransport());
        sockJsClients.add(sockJsClient);
        return sockJsClient;
    }

    /**
     * 기본 RestTemplate은 HttpURLConnection을 쓰는데, 이것은 Origin 헤더를 조용히 버린다.
     * origin 정책을 실제로 검증하려면 Origin을 그대로 보내는 JDK HttpClient를 써야 한다.
     */
    private static RestTemplateXhrTransport xhrTransport() {
        return new RestTemplateXhrTransport(new RestTemplate(new JdkClientHttpRequestFactory()));
    }

    Connection connect(Transport transport) throws Exception {
        return connect(transport, ALLOWED_ORIGIN);
    }

    Connection connect(Transport transport, String origin) throws Exception {
        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        handshake.setOrigin(origin);
        BlockingQueue<StompHeaders> connected = new LinkedBlockingQueue<>();
        StompSession session = newClient(transport)
                .connectAsync(url(transport), handshake, new StompSessionHandlerAdapter() {
                    @Override
                    public void afterConnected(StompSession s, StompHeaders headers) {
                        connected.add(headers);
                    }
                })
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        sessions.add(session);
        StompHeaders headers = connected.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(headers).as("CONNECTED 프레임 헤더").isNotNull();
        return new Connection(session, headers);
    }

    record Connection(StompSession session, StompHeaders connectedHeaders) {
    }

    /** 구독하고, 서버 브로커에 등록될 때까지 기다린다. */
    BlockingQueue<byte[]> subscribe(StompSession session, String destination) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        subscriptionLatches.put(destination, registered);
        BlockingQueue<byte[]> received = new LinkedBlockingQueue<>();
        session.subscribe(destination, new StompSessionHandlerAdapter() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((byte[]) payload);
            }
        });
        assertThat(registered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .as("%s 구독 등록", destination)
                .isTrue();
        return received;
    }

    private CountDownLatch latch(String destination) {
        return subscriptionLatches.computeIfAbsent(destination, d -> new CountDownLatch(1));
    }

    void send(StompSession session, String destination, String body) {
        StompHeaders headers = new StompHeaders();
        headers.setDestination(destination);
        headers.setContentType(MediaType.APPLICATION_JSON);
        session.send(headers, body.getBytes(StandardCharsets.UTF_8));
    }

    void ping(StompSession session, String nonce, long clientTime) throws IOException {
        send(session, "/app/ping", JSON.writeValueAsString(Map.of("nonce", nonce, "clientTime", clientTime)));
    }

    static com.fasterxml.jackson.databind.JsonNode receive(BlockingQueue<byte[]> queue)
            throws InterruptedException, IOException {
        byte[] payload = queue.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(payload).as("%d초 안에 메시지 수신", TIMEOUT_SECONDS).isNotNull();
        return JSON.readTree(payload);
    }
}
