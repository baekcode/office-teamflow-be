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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamflow.auth.token.AccessTokenIssuer;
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

    /** 설정 파일에 허용된 origin. 정상 흐름 테스트는 이 값으로 접속한다. */
    static final String ALLOWED_ORIGIN = "http://localhost:5173";
    /** 비동기 응답을 기다리는 최대 시간. 이 안에 안 오면 유실로 본다. */
    static final long TIMEOUT_SECONDS = 5;
    static final ObjectMapper JSON = new ObjectMapper();

    /** 클라이언트가 쓸 수 있는 세 가지 전송 방식(순수 WebSocket, SockJS WebSocket, SockJS XHR 폴백). */
    enum Transport { NATIVE, SOCKJS_WEBSOCKET, SOCKJS_XHR }

    /** 테스트마다 다른 사용자를 만들기 위한 userId. STOMP CONNECT는 DB를 조회하지 않아 실제 행이 없어도 된다. */
    private static final AtomicLong USER_IDS = new AtomicLong(1_000_000);

    @LocalServerPort
    int port;

    @Autowired
    AccessTokenIssuer accessTokenIssuer;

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

    /** 테스트마다 STOMP 하트비트용 스케줄러를 만들고 구독 관찰 인터셉터를 붙인다. */
    @BeforeEach
    void setUpClientSupport() {
        // 1) 준비: 하트비트용 스케줄러를 만들고, 구독 등록을 관찰하는 인터셉터를 서버 inbound 채널에 붙인다
        clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setThreadNamePrefix("test-stomp-client-");
        clientScheduler.initialize();
        clientInboundChannel.addInterceptor(subscriptionProbe);
    }

    /** 열린 세션·클라이언트를 모두 닫고 인터셉터를 떼어, 다음 테스트(공유 컨텍스트)에 영향이 없게 한다. */
    @AfterEach
    void tearDownClients() {
        // 1) 정리: 열린 세션을 끊고 클라이언트·스케줄러를 멈추며 인터셉터를 떼어, 공유 컨텍스트의 다음 테스트에 영향이 없게 한다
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

    /** 전송 방식에 맞는 접속 URL(/ws 또는 /ws-sockjs). */
    String url(Transport transport) {
        // 1) 주소 선택: 순수 WebSocket이면 /ws(ws://), SockJS 계열이면 /ws-sockjs(http://)이다
        return transport == Transport.NATIVE
                ? "ws://localhost:" + port + "/ws"
                : "http://localhost:" + port + "/ws-sockjs";
    }

    /** 전송 방식별 STOMP 클라이언트를 만들고 종료 대상으로 등록한다. 페이로드는 원본 바이트로 다룬다. */
    WebSocketStompClient newClient(Transport transport) {
        // 1) 전송별 클라이언트: 방식마다 WebSocket 또는 SockJS(WebSocket·XHR) 전송을 골라 STOMP 클라이언트를 만든다
        WebSocketStompClient client = switch (transport) {
            case NATIVE -> new WebSocketStompClient(new StandardWebSocketClient());
            case SOCKJS_WEBSOCKET -> new WebSocketStompClient(
                    sockJs(new WebSocketTransport(new StandardWebSocketClient())));
            case SOCKJS_XHR -> new WebSocketStompClient(sockJs(xhrTransport()));
        };

        // 2) 공통 설정: 페이로드를 바이트 그대로 다루는 변환기와 스케줄러를 달고, 종료 대상으로 등록한다
        client.setMessageConverter(new SimpleMessageConverter());
        client.setTaskScheduler(clientScheduler);
        clients.add(client);
        return client;
    }

    /** 주어진 전송 방식을 감싼 SockJS 클라이언트. info 요청은 XHR로 보낸다. */
    private SockJsClient sockJs(org.springframework.web.socket.sockjs.client.Transport transport) {
        // 1) SockJS 구성: 지정한 전송만 쓰고 info 요청은 XHR로 보내며, 종료 대상으로 등록한다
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
        // 1) XHR 전송: Origin 헤더를 버리지 않는 JDK HttpClient 기반 요청 팩토리를 써서 origin 정책을 실제로 검증한다
        return new RestTemplateXhrTransport(new RestTemplate(new JdkClientHttpRequestFactory()));
    }

    /** 다른 테스트와 겹치지 않는 새 userId. */
    static long newUserId() {
        // 1) 번호 발급: 원자적 카운터로 동시에 호출돼도 겹치지 않는다
        return USER_IDS.incrementAndGet();
    }

    /** 해당 사용자의 유효한 Access Token을 Authorization 헤더 값으로 만든다. */
    String bearer(long userId) {
        // 1) 헤더 값 생성: 서버의 발급기로 해당 사용자의 실제 서명 토큰을 만들어 Bearer 형태로 돌려준다
        return "Bearer " + accessTokenIssuer.issue(userId).value();
    }

    /** 새 사용자의 유효한 토큰으로 CONNECT한다. */
    Connection connect(Transport transport) throws Exception {
        // 1) 위임: 허용된 기본 origin으로 접속한다
        return connect(transport, ALLOWED_ORIGIN);
    }

    /** 지정한 Origin으로 새 사용자 CONNECT. Origin 정책 테스트가 토큰 없음 때문에 엉뚱하게 통과하지 않게 항상 유효 토큰을 쓴다. */
    Connection connect(Transport transport, String origin) throws Exception {
        // 1) 위임: 새 사용자 번호로 접속한다
        return connectAs(transport, origin, newUserId());
    }

    /** 같은 사용자로 여러 세션을 열어야 할 때 userId를 지정해 CONNECT한다. */
    Connection connectAs(Transport transport, long userId) throws Exception {
        // 1) 위임: 허용된 기본 origin과 지정한 사용자로 접속한다
        return connectAs(transport, ALLOWED_ORIGIN, userId);
    }

    /** CONNECT 후 CONNECTED 프레임까지 받아 성공한 연결을 돌려준다. */
    private Connection connectAs(Transport transport, String origin, long userId) throws Exception {
        // 1) 접속: 해당 사용자의 토큰으로 CONNECT하고 세션이 만들어질 때까지 기다린다
        SessionEvents events = new SessionEvents();
        StompSession session = openSession(transport, origin, bearer(userId), events)
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        // 2) 확인: CONNECTED 프레임 헤더를 받았는지 확인해 연결 성공을 보장한다
        StompHeaders headers = events.connected.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(headers).as("CONNECTED 프레임 헤더").isNotNull();
        return new Connection(session, headers, events);
    }

    /** CONNECT를 시도한다. authorization이 null이면 Authorization 헤더를 넣지 않는다. */
    CompletableFuture<StompSession> openSession(Transport transport, String origin, String authorization,
                                                SessionEvents events) {
        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        handshake.setOrigin(origin);
        StompHeaders connectHeaders = new StompHeaders();
        if (authorization != null) {
            connectHeaders.add("Authorization", authorization);
        }
        return newClient(transport)
                .connectAsync(url(transport), handshake, connectHeaders, events)
                .whenComplete((session, error) -> {
                    if (session != null) {
                        sessions.add(session);
                    }
                });
    }

    /** 세션 수준에서 일어난 일: CONNECTED, ERROR 프레임의 message 헤더, 연결 끊김. */
    static class SessionEvents extends StompSessionHandlerAdapter {
        final BlockingQueue<StompHeaders> connected = new LinkedBlockingQueue<>();
        final BlockingQueue<String> errorFrames = new LinkedBlockingQueue<>();
        final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public void afterConnected(StompSession session, StompHeaders headers) {
            // 1) 기록: CONNECTED 프레임 헤더를 수신함에 넣는다
            connected.add(headers);
        }

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            // 1) 기록: 세션 수준 프레임은 ERROR뿐이므로 message 헤더(오류 코드)를 수신함에 넣는다
            errorFrames.add(String.valueOf(headers.getFirst("message")));
        }

        @Override
        public void handleTransportError(StompSession session, Throwable exception) {
            // 1) 종료 알림: 연결이 끊기면 closed 래치를 풀어 "연결 종료" 판정을 가능하게 한다
            closed.countDown();
        }
    }

    /** 성공한 연결: 세션, CONNECTED 헤더, 세션 이벤트 수신함. */
    record Connection(StompSession session, StompHeaders connectedHeaders, SessionEvents events) {
    }

    /** 구독하고, 서버 브로커에 등록될 때까지 기다린다. */
    BlockingQueue<byte[]> subscribe(StompSession session, String destination) throws InterruptedException {
        // 1) 등록 대기 준비: 서버 브로커에 등록됐는지 알려 줄 래치를 목적지별로 걸어 둔다
        CountDownLatch registered = new CountDownLatch(1);
        subscriptionLatches.put(destination, registered);
        BlockingQueue<byte[]> received = new LinkedBlockingQueue<>();

        // 2) 구독: 받은 메시지를 바이트 그대로 큐에 쌓는 핸들러로 구독한다
        session.subscribe(destination, new StompSessionHandlerAdapter() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                // 1) 수신 기록: 받은 페이로드를 구독 큐에 쌓는다
                received.add((byte[]) payload);
            }
        });

        // 3) 등록 확인: 서버가 구독을 처리할 때까지 기다린다. 기다리지 않으면 바로 뒤 SEND의 응답이 유실될 수 있다
        assertThat(registered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .as("%s 구독 등록", destination)
                .isTrue();
        return received;
    }

    /** 목적지별 구독 등록 래치. 관찰 인터셉터와 subscribe()가 같은 래치를 쓰도록 없으면 만든다. */
    private CountDownLatch latch(String destination) {
        // 1) 래치 공유: 관찰 인터셉터와 subscribe()가 같은 래치를 쓰도록 없으면 만들고 있으면 재사용한다
        return subscriptionLatches.computeIfAbsent(destination, d -> new CountDownLatch(1));
    }

    /** 원본 JSON 문자열을 그대로 SEND한다(깨진 JSON 재현에 쓴다). */
    void send(StompSession session, String destination, String body) {
        // 1) 프레임 구성·전송: 목적지와 JSON 콘텐츠 타입을 달아 본문 문자열을 UTF-8 바이트 그대로 보낸다
        StompHeaders headers = new StompHeaders();
        headers.setDestination(destination);
        headers.setContentType(MediaType.APPLICATION_JSON);
        session.send(headers, body.getBytes(StandardCharsets.UTF_8));
    }

    /** 정상 형식의 PingRequest를 /app/ping으로 보낸다. */
    void ping(StompSession session, String nonce, long clientTime) throws IOException {
        // 1) 요청 생성: nonce·clientTime을 JSON으로 직렬화해 /app/ping으로 보낸다
        send(session, "/app/ping", JSON.writeValueAsString(Map.of("nonce", nonce, "clientTime", clientTime)));
    }

    /** 수신함에서 메시지 한 건을 기다려 JSON으로 파싱한다. 시간 안에 없으면 실패. */
    static com.fasterxml.jackson.databind.JsonNode receive(BlockingQueue<byte[]> queue)
            throws InterruptedException, IOException {
        // 1) 수신 대기: 제한 시간 안에 한 건이 올 때까지 기다리고, 없으면 실패시킨다
        byte[] payload = queue.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(payload).as("%d초 안에 메시지 수신", TIMEOUT_SECONDS).isNotNull();

        // 2) 파싱: 바이트를 JSON 트리로 바꿔 필드를 검사할 수 있게 한다
        return JSON.readTree(payload);
    }
}
