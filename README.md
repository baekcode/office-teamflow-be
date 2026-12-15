# office-teamflow-be

office-teamflow 백엔드. Spring Boot 기반 REST + STOMP(WebSocket) 서버.

- Java 21 (Gradle toolchain), Spring Boot 3.5.16, Gradle Wrapper 9.9.4
- Spring WebSocket + STOMP (SockJS 폴백), Simple Broker
- Spring Data JPA + H2

## 실행 방법

### 요구 사항
- JDK 21 설치 필요. 기본 JDK가 더 높아도 Gradle이 설치된 JDK 21을 toolchain으로 자동으로 찾는다.
- Gradle 설치는 필요 없다. Wrapper가 첫 실행 때 Gradle 9.9.4를 내려받는다.

### 명령
```bash
# 저장소 루트(office-teamflow-be)에서 실행
./gradlew bootRun     # http://localhost:8080, 기본 프로필 local
./gradlew test        # test 프로필로 단위·통합 테스트 실행
```

- H2 콘솔(local): http://localhost:8080/h2-console
  - JDBC URL `jdbc:h2:file:./data/teamflow`, 사용자 `sa`, 비밀번호 없음
  - DB 파일은 저장소 루트의 `data/`에 생긴다(git 제외).

## 설정

설정 파일은 `.properties`만 쓰고 프로필별로 나눈다.

| 파일 | 용도 |
|---|---|
| `application.properties` | 공통 설정. 기본 프로필 `local`, 포트 8080 |
| `application-local.properties` | 로컬 개발. H2 파일 모드, H2 콘솔 활성화 |
| `application-test.properties` | 테스트. H2 메모리 모드 |

| 키 | 기본값(local) | 설명 |
|---|---|---|
| `teamflow.allowed-origins` | `http://localhost:5173` | CORS와 WebSocket 핸드셰이크에서 허용할 origin. 쉼표로 구분 |

- 환경 변수로 덮어쓴다: `TEAMFLOW_ALLOWED_ORIGINS=http://a,http://b ./gradlew bootRun`
- 값이 비어 있거나 `*`가 들어 있거나 `http(s)://`로 시작하지 않으면 서버가 기동에 실패한다.

## 폴더 구조

```
office-teamflow-be/
├─ build.gradle, settings.gradle, gradlew, gradle/wrapper/
└─ src/
   ├─ main/
   │  ├─ java/com/teamflow/
   │  │  ├─ TeamflowApplication.java
   │  │  ├─ global/
   │  │  │  ├─ config/      # TeamflowProperties(origin 검증), WebConfig(CORS),
   │  │  │  │               # WebSocketConfig, WebSocketSchedulerConfig(heartbeat), ClockConfig
   │  │  │  └─ error/       # ErrorMessage, StompErrorCode, StompExceptionHandler
   │  │  └─ realtime/       # PingController, dto/PingRequest, dto/PongResponse
   │  └─ resources/         # application*.properties
   └─ test/java/com/teamflow/
      ├─ global/config/, realtime/   # 단위 테스트
      └─ integration/                # 통합 테스트 (실제 STOMP 클라이언트)
```

## STOMP

### 연결
| 항목 | 값 |
|---|---|
| 네이티브 WebSocket 엔드포인트 | `/ws` |
| SockJS 엔드포인트 | `/ws-sockjs` |
| 클라이언트 → 서버 prefix | `/app` |
| 브로커 prefix | `/topic`(브로드캐스트), `/queue`(개인) |
| 개인 대상 prefix | `/user` |
| heartbeat | 10000ms / 10000ms |
| 허용 origin | `teamflow.allowed-origins`. 그 밖의 origin은 403으로 거부 |
| 인증 | 아직 없음 (origin 제한만 적용) |

### Destination
| Destination | 방향 | 페이로드 |
|---|---|---|
| `/app/ping` | 클라이언트 → 서버 | `PingRequest` |
| `/user/queue/pong` | 서버 → 보낸 세션에만 | `PongResponse` |
| `/user/queue/errors` | 서버 → 보낸 세션에만 | `ErrorMessage` |

### 페이로드
프론트([office-teamflow-fe](https://github.com/baekcode/office-teamflow-fe)) `src/types/events.ts`와 이 표가 1:1로 맞아야 한다.

| 타입 | 필드 | Java 타입 | TS 타입 | 설명 |
|---|---|---|---|---|
| `PingRequest` | `nonce` | `String` (공백 불가, 최대 64자) | `string` | 클라이언트가 만든 요청 식별자 |
| | `clientTime` | `long` | `number` | 클라이언트 전송 시각 (epoch ms) |
| `PongResponse` | `nonce` | `String` | `string` | 요청의 nonce를 그대로 돌려줌 |
| | `clientTime` | `long` | `number` | 요청의 clientTime을 그대로 돌려줌 |
| | `serverTime` | `long` | `number` | 서버 처리 시각 (epoch ms) |
| `ErrorMessage` | `code` | `String` | `string` | `VALIDATION_FAILED`(검증 실패), `INVALID_PAYLOAD`(JSON 파싱 실패), `INTERNAL_ERROR`(그 밖의 오류) |
| | `message` | `String` | `string` | 사람이 읽는 설명. 서버 Locale에 따라 바뀌므로 분기는 `code`로 한다 |

## 테스트

`./gradlew test`로 전부 실행된다(52개).

| 구분 | 위치 | 내용 |
|---|---|---|
| 단위 (17) | `global/config`, `realtime`, `TeamflowApplicationTests` | origin 설정 검증, ping 응답(고정 Clock), PingRequest 검증, 컨텍스트 로딩 |
| 통합 (35) | `integration/` | 네이티브·SockJS(WebSocket, XHR) ping/pong, 보낸 세션에만 전달, heartbeat, 오류 큐, 허용 외 origin 거부, 잘못된 origin 설정 시 기동 실패 |
