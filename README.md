# office-teamflow-be

office-teamflow 백엔드. Spring Boot 기반 REST + STOMP(WebSocket) 서버.

- Java 21, Spring Boot 3.5.16, Gradle Wrapper 9.9.4
- Spring WebSocket + STOMP (SockJS 폴백), Simple Broker
- Spring Data JPA + H2
- Spring Security + JWT(HS256, `spring-boot-starter-oauth2-resource-server`의 `JwtEncoder`/`JwtDecoder`)

## REST와 STOMP(WebSocket)의 역할

이 서버는 통신 방식을 두 가지 쓴다. 원칙은 **"저장·조회는 REST, 변경 알림은 STOMP"**다.

| | REST (HTTP) | STOMP (WebSocket, SockJS 폴백) |
|---|---|---|
| 방향 | 클라이언트가 요청하면 서버가 한 번 응답한다 | 연결을 계속 열어 두고, 서버가 필요할 때 먼저 보낸다 |
| 맡는 일 | 데이터 생성·수정·삭제·조회, 인증 | 변경 사항을 여러 사용자 화면에 실시간으로 알림 |
| 지금 쓰는 곳 | 회원가입, 로그인, 토큰 갱신(refresh), 로그아웃, 내 정보(`/api/users/me`) | 연결 확인용 ping/pong(`/app/ping` → `/user/queue/pong`), 처리 오류 알림(`/user/queue/errors`) |
| 이후 단계 | 워크스페이스·보드·컬럼·카드·댓글 CRUD | 같은 보드를 보는 사용자에게 카드 이동·수정·댓글을 알림(`/topic/boards/{boardId}`) |

### 왜 나눠 쓰는가

**저장과 인증을 REST로 하는 이유**
- **결과가 분명하다.** 요청마다 상태 코드(201, 401, 409, 503 등)와 오류 코드로 성공·실패를 돌려준다. 클라이언트는 그 결과를 보고 다시 시도하거나 화면을 되돌린다. STOMP로 저장하면 "저장됐는지"를 알려줄 응답 구조를 따로 만들어야 한다.
- **쿠키를 쓸 수 있다.** refresh 토큰은 JS가 읽지 못하는 HttpOnly 쿠키에 둔다. 쿠키는 HTTP 응답의 `Set-Cookie`로만 설정할 수 있어서 로그인·refresh·로그아웃은 REST여야 한다.
- **검증·권한·트랜잭션을 한 요청 안에서 끝낸다.** Bean Validation, Spring Security, `@Transactional`, 동시성 처리(유니크 제약, 조건부 UPDATE, 행 잠금)가 요청 하나 단위로 적용되고, 그 결과가 응답 하나로 돌아온다.
- **다루기 쉽다.** curl이나 테스트 코드로 바로 호출할 수 있고, 재시도(`Retry-After`)·CORS 같은 HTTP 규칙을 그대로 쓴다.

**변경 알림을 STOMP로 하는 이유**
- **서버가 먼저 보낼 수 있다.** REST는 클라이언트가 물어봐야만 답한다. 다른 사람이 카드를 옮긴 것을 바로 보려면, 서버가 열린 연결로 먼저 밀어줘야 한다. 몇 초마다 다시 조회(폴링)하는 방식보다 빠르고 요청 수도 적다.
- **구독 단위로 보낼 수 있다.** STOMP는 목적지(destination)를 구독하는 구조다. "이 보드를 보는 사람에게만"(`/topic/...`)이나 "요청한 세션에만"(`/user/queue/...`)처럼 받는 사람을 고르기 쉽다. 순수 WebSocket이면 이런 라우팅을 직접 만들어야 한다.
- **연결 관리가 들어 있다.** heartbeat(10초)로 끊김을 알아채고, 클라이언트가 자동으로 다시 연결한다. WebSocket이 막힌 환경에서는 SockJS로 바꿔 연결한다.

### 둘을 함께 쓰는 순서
1. 클라이언트가 변경을 **REST로 보낸다**. 서버가 검증하고 DB에 저장한다.
2. 저장이 **커밋된 뒤에** 서버가 STOMP로 변경 이벤트를 발행한다. 커밋 전에 보내면, 롤백된 변경을 다른 사람이 보게 될 수 있다.
3. 다른 사용자의 화면은 이벤트를 받아 갱신한다. 요청한 사용자는 먼저 화면을 바꿔 두고(낙관적 업데이트), 서버 이벤트로 최종 값을 맞춘다.
4. 서버가 단일 진실 공급원이다. 화면 값과 서버 이벤트가 다르면 서버 값을 따른다.

- 1단계에서는 1번(REST 인증)과 STOMP 연결·인증까지 구현했다. 2~4번의 보드 이벤트 발행은 보드 기능 단계에서 추가한다.
- 두 방식 모두 같은 JWT로 인증한다. REST는 `Authorization` 헤더를 요청마다 검사하고, STOMP는 CONNECT 때 검사한다.

## 실행 방법

### 요구 사항
- JDK 21이 필요하다. 기본 JDK가 더 높아도 Gradle이 설치된 JDK 21을 toolchain으로 자동으로 찾는다.
- Gradle은 설치하지 않아도 된다. Wrapper가 첫 실행 때 Gradle 9.9.4를 내려받는다.

### 명령
```bash
# 저장소 루트(office-teamflow-be)에서 실행
./gradlew bootRun     # http://localhost:8080, 기본 프로필 local
./gradlew test        # test 프로필로 단위·통합 테스트 실행
```

- JWT 비밀키
  - local 프로필에서 `TEAMFLOW_JWT_SECRET`이 없으면, 기동할 때 임시 키를 만들고 WARN 로그를 남긴다.
  - 임시 키는 그 실행에서만 쓰인다. 서버를 다시 시작하면 기존 토큰은 모두 무효가 된다.
  - 키를 고정하려면 32바이트 이상인 값을 넣는다.
  ```bash
  TEAMFLOW_JWT_SECRET="$(openssl rand -base64 48)" ./gradlew bootRun
  ```
- H2 콘솔(local): http://localhost:8080/h2-console
  - JDBC URL `jdbc:h2:file:./data/teamflow;LOCK_TIMEOUT=3000`, 사용자 `sa`, 비밀번호 없음
  - DB 파일은 저장소 루트의 `data/`에 생긴다(git 제외).

### 동작 확인 (curl)
```bash
B=http://localhost:8080; O=http://localhost:5173
curl -i -X POST $B/api/auth/signup -H "Origin: $O" -H 'Content-Type: application/json' \
  -d '{"email":"a@example.com","password":"Passw0rd!long","name":"에이"}'        # 201
curl -i -c jar -X POST $B/api/auth/login -H "Origin: $O" -H 'Content-Type: application/json' \
  -d '{"email":"a@example.com","password":"Passw0rd!long"}'                     # 200 + Set-Cookie
curl -i -b jar -c jar -X POST $B/api/auth/refresh -H "Origin: $O"               # 200 + 새 Set-Cookie
curl -i -b jar -X POST $B/api/auth/logout -H "Origin: $O"                       # 204 + 쿠키 삭제
```

## 설정

설정 파일은 `.properties`만 쓰고 프로필별로 나눈다.

| 파일 | 용도 |
|---|---|
| `application.properties` | 공통 설정. 기본 프로필 `local`, 포트 8080, JWT 설정 |
| `application-local.properties` | 로컬 개발. H2 파일 모드, H2 콘솔 활성화, 임시 JWT 키 허용 |
| `application-test.properties` | 테스트. H2 메모리 모드, 임시 JWT 키 허용 |

| 키 | 기본값 | 설명 |
|---|---|---|
| `teamflow.allowed-origins` | `http://localhost:5173` (local) | CORS와 WebSocket 핸드셰이크에서 허용할 origin. 쉼표로 구분. 환경 변수 `TEAMFLOW_ALLOWED_ORIGINS` |
| `teamflow.jwt.secret` | `${TEAMFLOW_JWT_SECRET:}` | HS256 서명 키. 32바이트 이상. 파일에 값을 적지 않는다 |
| `teamflow.jwt.allow-ephemeral-secret` | `false` (local·test는 `true`) | 비밀키가 비었을 때 임시 키를 허용할지. `false`인데 키가 없으면 기동 실패 |
| `teamflow.jwt.issuer` | `teamflow` | `iss` 클레임 |
| `teamflow.jwt.access-token-ttl` | `PT15M` | access 토큰 유효 시간 |
| `teamflow.jwt.refresh-token-ttl` | `P14D` | refresh 토큰 유효 시간 |
| `teamflow.auth.refresh-cookie-secure` | `true` (local·test는 `false`) | refresh 쿠키 `Secure` 속성. local은 http라서 끈다 |
| `spring.datasource.url`의 `LOCK_TIMEOUT` | `3000` (local·test) | 행 잠금 대기 상한(ms). H2는 JPA `lock.timeout` 힌트를 무시해서 URL로 정한다 |

- origin 값이 비어 있거나, `*`가 들어 있거나, `http(s)://`로 시작하지 않으면 서버가 기동에 실패한다.
- 예: `TEAMFLOW_ALLOWED_ORIGINS=http://a,http://b ./gradlew bootRun`

## 폴더 구조

```
office-teamflow-be/
├─ build.gradle, settings.gradle, gradlew, gradle/wrapper/
└─ src/
   ├─ main/
   │  ├─ java/com/teamflow/
   │  │  ├─ TeamflowApplication.java
   │  │  ├─ auth/
   │  │  │  ├─ controller/  # AuthController(가입·로그인·refresh·로그아웃), RefreshCookieFactory
   │  │  │  ├─ domain/      # RefreshToken 엔티티
   │  │  │  ├─ dto/         # SignupRequest, LoginRequest, TokenResponse
   │  │  │  ├─ repository/  # RefreshTokenRepository(조건부 UPDATE로 폐기)
   │  │  │  ├─ service/     # AuthService(rotation·재사용 감지·사용자 행 잠금), IssuedTokens, RefreshResult
   │  │  │  └─ token/       # AccessTokenIssuer(JWT), RefreshTokenCodec(난수·SHA-256)
   │  │  ├─ user/           # User 엔티티, UserRepository(findByIdForUpdate), UserService, UserController(/api/users/me)
   │  │  ├─ global/
   │  │  │  ├─ config/      # TeamflowProperties(origin 검증), WebSocketConfig, WebSocketSchedulerConfig(heartbeat),
   │  │  │  │               # StrictJsonMapper(타입 엄격 JSON), ClockConfig
   │  │  │  ├─ security/    # SecurityConfig(필터 체인·CORS·PBKDF2), JwtConfig, JwtSecretResolver,
   │  │  │  │               # RefreshOriginFilter, StompAuthChannelInterceptor, StompDestinationPolicy,
   │  │  │  │               # JSON 401/403 핸들러
   │  │  │  └─ error/       # ErrorCode, ErrorResponse, GlobalExceptionHandler(REST),
   │  │  │                  # ErrorMessage, StompErrorCode, StompExceptionHandler(STOMP)
   │  │  └─ realtime/       # PingController, dto/PingRequest, dto/PongResponse
   │  └─ resources/         # application*.properties
   └─ test/java/com/teamflow/
      ├─ auth/, global/, realtime/, support/   # 단위 테스트
      └─ integration/                          # 통합 테스트 (실제 서버, 실제 STOMP 클라이언트)
```

## ERD (구현된 테이블)

```
users 1 ─< refresh_tokens
```

| 테이블 | 컬럼 | 설명 |
|---|---|---|
| `users` | `id` PK | |
| | `email` UK(`uk_users_email`) | 앞뒤 공백을 지우고 소문자로 저장 |
| | `password_hash` | PBKDF2 해시 |
| | `name` | 최대 50자 |
| | `created_at` | |
| `refresh_tokens` | `id` PK | |
| | `user_id` FK → `users.id` | 인덱스 `idx_refresh_tokens_user_id` |
| | `token_hash` UK | 토큰 원문은 저장하지 않고 SHA-256 해시만 저장 |
| | `family_id` | 같은 로그인에서 이어진 토큰 묶음. 인덱스 `idx_refresh_tokens_family_id` |
| | `expires_at` | |
| | `revoked_at` NULL | 폐기 시각. NULL이면 살아 있는 토큰 |
| | `created_at` | |

## 인증

### 비밀번호
- PBKDF2(`Pbkdf2PasswordEncoder`, Spring Security 5.8 기본값)로 해시한다.
- BCrypt는 72바이트를 넘는 비밀번호를 잘라 쓰기 때문에 쓰지 않는다.
- 없는 이메일로 로그인해도 같은 비용의 해시 비교를 한다. 응답 시간으로 가입 여부가 드러나지 않게 하기 위해서다.

### Access 토큰 (JWT)
- 서명은 HS256이다. 클레임은 `sub`(userId 문자열), `iss`, `iat`, `exp`다.
- 보내는 방법
  - REST: `Authorization: Bearer <token>` 헤더
  - STOMP: CONNECT 헤더 `Authorization: Bearer <token>`
- 서버의 Principal 이름은 userId 문자열이다. `@SendToUser`도 이 값을 기준으로 보낸다.

### Refresh 토큰
- 32바이트 난수를 base64url로 만든 불투명 문자열이며, JWT가 아니다.
- 쿠키 `teamflow_refresh`의 속성은 `HttpOnly; SameSite=Strict; Path=/api/auth; Max-Age=1209600`이다. `Secure`는 설정값을 따른다.
- 쓸 때마다 새로 발급한다(rotation).
- 폐기된 토큰이 다시 오면 재사용(탈취 의심)으로 보고, 그 사용자의 살아 있는 refresh 토큰을 전부 폐기한다.
- `/api/auth/refresh`와 `/api/auth/logout`은 `Origin` 헤더가 있으면 허용 origin인지 확인한다. 아니면 403 `FORBIDDEN_ORIGIN`으로 응답한다(CSRF 방어 보강).

### 동시성
| 상황 | 처리 |
|---|---|
| 같은 이메일로 동시 가입 | DB 유니크 제약이 최종 판정한다. 위반은 409 `EMAIL_ALREADY_EXISTS`. N개를 동시에 보내면 정확히 1개만 201 |
| 같은 refresh 토큰을 동시에 사용 | `UPDATE ... SET revoked_at=:now WHERE token_hash=:hash AND revoked_at IS NULL AND expires_at > :now` 한 문장으로 폐기를 선점한다. 1행이 바뀐 요청만 새 토큰을 받고, 진 쪽은 재사용으로 처리된다 |
| refresh·logout·재사용 감지가 겹침 | 토큰을 폐기하기 전에 토큰 주인의 사용자 행을 `SELECT ... FOR UPDATE`(`UserRepository.findByIdForUpdate`)로 잠근다. 같은 사용자의 세 작업은 한 줄로 서서 실행되므로, 커밋 전이라 안 보이던 새 토큰이 logout의 폐기에서 빠지지 않는다 |
| 잠금 대기 3초 초과 | 503 `TEMPORARILY_UNAVAILABLE` + `Retry-After: 1`. 트랜잭션이 롤백돼 토큰은 소모되지 않고 쿠키도 지우지 않는다. logout도 같다(204 대신 503) |

- 사용자 행을 잠그는 이유: 경합을 일으키는 새 토큰 행은 아직 없어서 미리 잠글 수 없다. 그래서 세 작업이 공통으로 가리키는 사용자 행을 잠근다.
- 알려진 한계: 같은 브라우저의 탭 여러 개가 동시에 refresh하면, 진 탭이 재사용으로 처리돼 다시 로그인해야 한다. 같은 탭 안에서는 프론트가 refresh 요청을 하나로 묶는다.

## REST API

| Method | Path | 인증 | 요청 | 성공 응답 | 실패 |
|---|---|---|---|---|---|
| POST | `/api/auth/signup` | 없음 | `SignupRequest` | 201 `UserResponse` | 400 `VALIDATION_FAILED`·`INVALID_PAYLOAD`, 409 `EMAIL_ALREADY_EXISTS` |
| POST | `/api/auth/login` | 없음 | `LoginRequest` | 200 `TokenResponse` + Set-Cookie | 400 `VALIDATION_FAILED`·`INVALID_PAYLOAD`, 401 `INVALID_CREDENTIALS` |
| POST | `/api/auth/refresh` | refresh 쿠키 | 없음 | 200 `TokenResponse` + 새 Set-Cookie | 401 `INVALID_REFRESH_TOKEN`(쿠키 삭제), 403 `FORBIDDEN_ORIGIN`, 503 `TEMPORARILY_UNAVAILABLE` |
| POST | `/api/auth/logout` | refresh 쿠키(없어도 됨) | 없음 | 204 + 쿠키 삭제 | 403 `FORBIDDEN_ORIGIN`, 503 `TEMPORARILY_UNAVAILABLE` |
| GET | `/api/users/me` | Bearer | 없음 | 200 `UserResponse` | 401 `UNAUTHORIZED` |

- 이메일이 없을 때와 비밀번호가 틀렸을 때 모두 401 `INVALID_CREDENTIALS`, 같은 메시지로 응답한다(가입 여부 노출 금지).
- 인증이 필요한 API에 토큰이 없거나 잘못됐으면 401 `UNAUTHORIZED`, 권한이 없으면 403 `FORBIDDEN`이다.
- CORS
  - 허용 origin: `teamflow.allowed-origins`
  - `allowCredentials=true`
  - 허용 헤더: `Authorization, Content-Type, X-Client-Request-Id`
  - 노출 헤더: `Retry-After`

### 오류 코드 (`ErrorResponse.code`)
| 코드 | HTTP | 뜻 |
|---|---|---|
| `VALIDATION_FAILED` | 400 | 요청 값 검증 실패. `fieldErrors`에 필드별 사유가 들어 있다 |
| `INVALID_PAYLOAD` | 400 | 본문을 JSON으로 해석할 수 없음(형식 오류, 타입 불일치) |
| `UNAUTHORIZED` | 401 | 인증 필요(토큰 없음·만료·위조) |
| `INVALID_CREDENTIALS` | 401 | 이메일 또는 비밀번호 불일치 |
| `INVALID_REFRESH_TOKEN` | 401 | refresh 토큰 없음·만료·폐기·재사용 |
| `FORBIDDEN` | 403 | 권한 없음 |
| `FORBIDDEN_ORIGIN` | 403 | 허용되지 않은 Origin |
| `NOT_FOUND` | 404 | 없는 경로 |
| `METHOD_NOT_ALLOWED` | 405 | 지원하지 않는 HTTP 메서드 |
| `EMAIL_ALREADY_EXISTS` | 409 | 이미 가입된 이메일 |
| `TEMPORARILY_UNAVAILABLE` | 503 | 잠금 대기 초과. `Retry-After`초 뒤 다시 시도한다 |
| `INTERNAL_ERROR` | 500 | 그 밖의 서버 오류. 내부 정보는 응답에 넣지 않는다 |

### REST 페이로드
프론트([office-teamflow-fe](https://github.com/baekcode/office-teamflow-fe)) `src/types/api.ts`와 이 표가 1:1로 맞아야 한다.

| 타입 | 필드 | Java 타입 | TS 타입 | 규칙 |
|---|---|---|---|---|
| `SignupRequest` | `email` | `String` | `string` | 이메일 형식, 최대 255자 |
| | `password` | `String` | `string` | 8~64자 |
| | `name` | `String` | `string` | 공백 불가, 최대 50자 |
| `LoginRequest` | `email` | `String` | `string` | 공백 불가 |
| | `password` | `String` | `string` | 공백 불가 |
| `UserResponse` | `id` | `Long` | `number` | |
| | `email` | `String` | `string` | |
| | `name` | `String` | `string` | |
| `TokenResponse` | `accessToken` | `String` | `string` | |
| | `tokenType` | `String` | `'Bearer'` | 항상 `Bearer` |
| | `expiresIn` | `long` | `number` | access 토큰 남은 초 |
| | `user` | `UserResponse` | `UserResponse` | |
| `ErrorResponse` | `code` | `String` | `string` | 위 오류 코드 표 |
| | `message` | `String` | `string` | 사람이 읽는 설명. 분기는 `code`로 한다 |
| | `fieldErrors` | `List<FieldError>` 또는 `null` | `FieldError[] \| null` | `VALIDATION_FAILED`일 때만 값이 있다 |
| `FieldError` | `field` | `String` | `string` | 요청 필드 이름 |
| | `message` | `String` | `string` | |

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
| 허용 origin | `teamflow.allowed-origins`. 그 밖의 origin은 핸드셰이크에서 403 |
| 인증 | CONNECT 헤더 `Authorization: Bearer <accessToken>` 필수. 토큰 만료는 CONNECT 때만 검사하고 연결은 유지한다. 재연결 때 새 토큰으로 다시 검사한다 |

### 권한 규칙
| 프레임 | 규칙 | 위반 시 |
|---|---|---|
| CONNECT | 유효한 JWT가 있어야 한다 | ERROR `message: UNAUTHORIZED` 후 연결 종료 |
| SUBSCRIBE | 허용 목록과 정확히 일치해야 한다(지금은 `/user/queue/pong`, `/user/queue/errors`). `* ? { }`가 들어간 목적지는 거부한다 | ERROR `message: FORBIDDEN` 후 연결 종료 |
| SEND | `/app/` 아래로만 보낼 수 있다. 브로커 목적지(`/topic`, `/queue`, `/user`)에 직접 보내면 거부한다 | ERROR `message: FORBIDDEN` |
| MESSAGE·RECEIPT·ERROR·CONNECTED | 서버만 보내는 명령이라 클라이언트가 보내면 거부한다(가짜 메시지 주입 방지) | ERROR `message: FORBIDDEN` |

- 패턴 문자를 막는 이유: simple broker는 구독 목적지를 패턴으로 해석하기 때문에, 패턴으로 구독하면 남의 큐를 볼 수 있다.
- `/topic/**`는 권한 검사를 넣는 단계(2단계 이후)까지 전부 거부한다.

### Destination
| Destination | 방향 | 페이로드 |
|---|---|---|
| `/app/ping` | 클라이언트 → 서버 | `PingRequest` |
| `/user/queue/pong` | 서버 → 보낸 세션에만 | `PongResponse` |
| `/user/queue/errors` | 서버 → 보낸 세션에만 | `ErrorMessage` |

### 페이로드
프론트 `src/types/events.ts`와 이 표가 1:1로 맞아야 한다.

| 타입 | 필드 | Java 타입 | TS 타입 | 설명 |
|---|---|---|---|---|
| `PingRequest` | `nonce` | `String` (공백 불가, 최대 64자) | `string` | 클라이언트가 만든 요청 식별자 |
| | `clientTime` | `long` (필수) | `number` | 클라이언트 전송 시각 (epoch ms) |
| `PongResponse` | `nonce` | `String` | `string` | 요청의 nonce를 그대로 돌려줌 |
| | `clientTime` | `long` | `number` | 요청의 clientTime을 그대로 돌려줌 |
| | `serverTime` | `long` | `number` | 서버 처리 시각 (epoch ms) |
| `ErrorMessage` | `code` | `String` | `string` | `VALIDATION_FAILED`(검증 실패, `clientTime` 누락 포함), `INVALID_PAYLOAD`(JSON 파싱 실패, 타입 불일치), `INTERNAL_ERROR`(그 밖의 오류) |
| | `message` | `String` | `string` | 사람이 읽는 설명. 서버 Locale에 따라 바뀌므로 분기는 `code`로 한다 |

- JSON은 타입을 엄격하게 읽는다(`StrictJsonMapper`). 숫자 자리에 문자열 `"5"`가 오거나 문자열 자리에 숫자가 오면 `INVALID_PAYLOAD`다. REST와 STOMP가 같은 규칙을 쓴다.

## 테스트

`./gradlew test`로 전부 실행된다(259개).

| 구분 | 위치 | 내용 |
|---|---|---|
| 단위 | `auth/`, `global/`, `realtime/` | 가입·로그인·refresh 서비스 규칙, 잠금 호출 순서(잠금 → 폐기), 동시 가입 경합, JWT 발급·검증, 비밀키 해석, STOMP 권한 인터셉터(패턴 구독·MESSAGE 주입 거부), 메시지 변환기 순서, 엄격 JSON, 오류 핸들러(503 + `Retry-After`), CORS 노출 헤더, origin 설정 검증, ping |
| 통합 | `integration/` | REST 인증 흐름(쿠키 속성, rotation, 재사용 감지, 금지 origin), 동시성(같은 토큰 동시 refresh, 동시 가입, logout×refresh 경합, 여러 기기 동시 refresh, 잠금 대기 초과 503), STOMP 인증(JWT 없는 CONNECT 거부, 구독·발행 권한), 비밀키 없을 때 기동 실패, 네이티브·SockJS ping/pong, heartbeat, 오류 큐, origin 거부 |
