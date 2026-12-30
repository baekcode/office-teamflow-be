package com.teamflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.global.security.JwtProperties;
import com.teamflow.support.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.JwtEncoder;

/** docs/design.md "1단계 계약" REST API. */
class AuthRestIntegrationTest extends StompIntegrationTestSupport {

    /** 만료·다른 issuer 토큰을 직접 만들기 위한 서명기. */
    @Autowired
    JwtEncoder jwtEncoder;

    @Autowired
    JwtProperties jwtProperties;

    private AuthApi api;

    /** 테스트마다 실제 서버 포트로 붙는 HTTP 도우미를 만든다. */
    @BeforeEach
    void setUpApi() {
        // 1) 도우미 생성: 이 테스트가 뜬 서버의 실제 포트로 요청을 보낸다
        api = new AuthApi(port);
    }

    // --- signup

    /**
     * 가입이 201과 {id,email,name}만 돌려주고 이메일(소문자·공백 제거)·이름(공백 제거)을 정규화하는지 확인한다.
     * 대소문자만 다른 중복 계정이 생기거나 응답에 비밀번호 같은 내부 필드가 노출되는 결함을 막는다.
     */
    @Test
    void signupReturns201WithNormalizedEmail() throws Exception {
        // 1) 실행: 대문자·앞뒤 공백이 섞인 이메일과 이름으로 가입한다
        String email = AuthApi.newEmail();
        AuthApi.Response response = api.signup("  " + email.toUpperCase(Locale.ROOT) + "  ", AuthApi.PASSWORD, "  홍길동  ");


        // 2) 판정: 응답 필드는 id/email/name뿐이고 값이 정규화돼 있으며, 정규화된 이메일로 로그인된다
        assertThat(response.status()).isEqualTo(201);
        assertThat(response.body().fieldNames()).toIterable().containsExactlyInAnyOrder("id", "email", "name");
        assertThat(response.body().get("id").isIntegralNumber()).isTrue();
        assertThat(response.body().get("email").asText()).isEqualTo(email);
        assertThat(response.body().get("name").asText()).isEqualTo("홍길동");
        assertThat(api.login(email, AuthApi.PASSWORD).status()).isEqualTo(200);
    }

    /** 잘못된 가입 입력(이메일 형식·길이, 비밀번호 7자·65자, 공백 이름, 51자 이름)과 오류가 보고돼야 할 필드. */
    static Stream<Arguments> invalidSignups() {
        // 1) 케이스 목록: (이메일, 비밀번호, 이름, 오류가 보고돼야 할 필드). 케이스마다 하나의 필드만 틀리게 만든다
        return Stream.of(
                Arguments.of("not-an-email", AuthApi.PASSWORD, "n", "email"),
                Arguments.of("", AuthApi.PASSWORD, "n", "email"),
                Arguments.of("a".repeat(64) + "@" + ("b".repeat(60) + ".").repeat(4) + "com", AuthApi.PASSWORD, "n", "email"),
                Arguments.of("v@example.com", "1234567", "n", "password"),
                Arguments.of("v@example.com", "p".repeat(65), "n", "password"),
                Arguments.of("v@example.com", AuthApi.PASSWORD, "   ", "name"),
                Arguments.of("v@example.com", AuthApi.PASSWORD, "n".repeat(51), "name"));
    }

    /** 잘못된 입력은 400 VALIDATION_FAILED이며 fieldErrors가 정확히 문제 필드만 가리키는지 확인한다. 엉뚱한 필드에 오류가 붙어 폼이 잘못 표시되는 결함을 막는다. */
    @ParameterizedTest
    @MethodSource("invalidSignups")
    void signupReportsFieldErrors(String email, String password, String name, String field) throws Exception {
        // 1) 실행: 한 필드만 잘못된 입력으로 가입을 시도한다
        AuthApi.Response response = api.signup(email, password, name);

        // 2) 판정: 400 VALIDATION_FAILED이고, fieldErrors가 정확히 그 필드만 가리키며 메시지가 비어 있지 않다
        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.body().fieldNames()).toIterable()
                .containsExactlyInAnyOrder("code", "message", "fieldErrors");
        assertThat(response.body().get("fieldErrors"))
                .extracting(e -> e.get("field").asText()).containsOnly(field);
        response.body().get("fieldErrors")
                .forEach(e -> assertThat(e.get("message").asText()).isNotBlank());
    }

    /** 경계 길이(이름 50자, 한글 64자 비밀번호)는 가입·로그인되고 63자 비밀번호는 거부되는지 확인한다. 바이트 길이로 잘못 검사해 한글 비밀번호가 잘리거나 거부되는 결함을 막는다. */
    @Test
    void signupAcceptsBoundaryLengthsIncludingMultibytePassword() throws Exception {
        // 1) 경계 입력으로 가입·로그인: 이름 50자, 한글 64자 비밀번호(바이트가 아니라 글자 수 기준)
        String email = AuthApi.newEmail();
        String password = "가".repeat(64);
        assertThat(api.signup(email, password, "n".repeat(50)).status()).isEqualTo(201);
        assertThat(api.login(email, password).status()).isEqualTo(200);

        // 2) 대조: 63자만 입력하면 다른 비밀번호이므로 거부된다(잘려서 통과하지 않음)
        assertThat(api.login(email, "가".repeat(63)).status()).isEqualTo(401);
    }

    /** 대소문자·공백만 다른 이메일 재가입이 409 EMAIL_ALREADY_EXISTS인지 확인한다. 정규화 누락으로 같은 사람이 계정을 둘 갖는 결함을 막는다. */
    @Test
    void duplicateEmailInAnyCaseReturns409() throws Exception {
        // 1) 준비·실행: 먼저 가입하고, 같은 이메일을 대문자·공백만 바꿔 다시 가입한다
        String email = AuthApi.newEmail();
        assertThat(api.signup(email, AuthApi.PASSWORD, "n").status()).isEqualTo(201);
        AuthApi.Response response = api.signup(" " + email.toUpperCase(Locale.ROOT), AuthApi.PASSWORD, "n");


        // 2) 판정: 409와 코드, 필드 오류는 없음(null)
        assertThat(response.status()).isEqualTo(409);
        assertThat(response.code()).isEqualTo("EMAIL_ALREADY_EXISTS");
        assertThat(response.body().get("fieldErrors").isNull()).isTrue();
    }

    /** 깨진 JSON 본문이 500이 아니라 400 INVALID_PAYLOAD로 응답되는지 확인한다. */
    @Test
    void brokenJsonReturns400() throws Exception {
        AuthApi.Response response = api.postRaw("/api/auth/signup", "{broken");

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo("INVALID_PAYLOAD");
    }

    // --- login

    /**
     * 로그인 응답 필드와 refresh 쿠키 속성(HttpOnly, SameSite=Strict, Path=/api/auth, 14일, Domain·Secure 없음)을 확인한다.
     * 쿠키가 JS에서 읽히거나 다른 경로·사이트로 전송되는 결함을 막는다. 테스트 프로필은 HTTP라 Secure가 없어야 한다.
     */
    @Test
    void loginReturnsTokenAndRefreshCookie() throws Exception {
        // 1) 준비·실행: 가입 후 대문자·공백이 섞인 이메일로 로그인한다
        String email = AuthApi.newEmail();
        api.signup(email, AuthApi.PASSWORD, "QA");
        AuthApi.Response response = api.login(" " + email.toUpperCase(Locale.ROOT), AuthApi.PASSWORD);


        // 2) 본문 판정: 필드 구성, tokenType, 15분(900초) 만료, 사용자 정보
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().fieldNames()).toIterable()
                .containsExactlyInAnyOrder("accessToken", "tokenType", "expiresIn", "user");
        assertThat(response.body().get("tokenType").asText()).isEqualTo("Bearer");
        assertThat(response.body().get("expiresIn").asLong()).isEqualTo(900);
        assertThat(response.body().get("user").get("email").asText()).isEqualTo(email);


        // 3) 쿠키 판정: 보안 속성이 설계대로이고, 값은 32바이트 base64url(43자)이다. 테스트 프로필은 HTTP라 Secure가 없어야 한다
        List<String> attributes = Arrays.stream(response.setCookie().split(";")).map(String::trim).toList();
        assertThat(attributes).contains("HttpOnly", "SameSite=Strict", "Path=/api/auth", "Max-Age=1209600");
        assertThat(attributes).noneMatch(a -> a.equalsIgnoreCase("Secure") || a.startsWith("Domain="));
        assertThat(response.refreshCookie()).matches("[A-Za-z0-9_-]{43}");
    }

    /** 없는 이메일과 틀린 비밀번호의 응답이 완전히 같은지 확인한다. 응답 차이로 가입 여부를 알아내는 계정 열거 결함을 막는다. */
    @Test
    void unknownEmailAndWrongPasswordAreIndistinguishable() throws Exception {
        // 1) 준비·실행: 같은 틀린 비밀번호로 존재하는 이메일과 없는 이메일을 각각 로그인한다
        String email = AuthApi.newEmail();
        api.signup(email, AuthApi.PASSWORD, "QA");
        AuthApi.Response wrongPassword = api.login(email, "wrong-password");
        AuthApi.Response unknownEmail = api.login(AuthApi.newEmail(), "wrong-password");


        // 2) 판정: 상태·코드·본문이 같고 쿠키도 없어서 응답만으로는 가입 여부를 구별할 수 없다
        assertThat(wrongPassword.status()).isEqualTo(401);
        assertThat(unknownEmail.status()).isEqualTo(401);
        assertThat(wrongPassword.code()).isEqualTo("INVALID_CREDENTIALS");
        assertThat(unknownEmail.body()).isEqualTo(wrongPassword.body());
        assertThat(wrongPassword.setCookie()).isNull();
        assertThat(unknownEmail.setCookie()).isNull();
    }

    // --- me

    /** 유효한 Access Token으로 /me가 로그인 응답의 user와 같은 값을 돌려주는지 확인한다. */
    @Test
    void meReturnsCurrentUser() throws Exception {
        // 1) 준비·실행: 가입·로그인으로 얻은 Access Token으로 /me를 호출한다
        String email = AuthApi.newEmail();
        JsonNode login = api.signupAndLogin(email).body();

        AuthApi.Response response = api.me("Bearer " + login.get("accessToken").asText());


        // 2) 판정: 로그인 응답의 user와 같은 값이어야 한다
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(login.get("user"));
    }

    /**
     * 토큰 없음, 형식 오류, Basic 스킴, 테스트 키 서명, 만료, 다른 issuer, 서명 제거(alg=none 유사), 삭제된 사용자 토큰이
     * 모두 401 UNAUTHORIZED인지 확인한다. 위조·만료 토큰이나 존재하지 않는 사용자 토큰으로 인증이 통과하는 결함을 막는다.
     */
    @Test
    void meRejectsMissingForgedExpiredAndForeignTokens() throws Exception {
        // 1) 준비: 거부돼야 할 Authorization 값. 없음 / 형식 오류 / Basic / 테스트 키 서명 / 만료 / 다른 issuer /
        //    서명 부분 제거 / 존재하지 않는 사용자(삭제 후 토큰이 남은 경우와 같은 상황)
        JsonNode login = api.signupAndLogin(AuthApi.newEmail()).body();
        long userId = login.get("user").get("id").asLong();
        String valid = login.get("accessToken").asText();
        List<String> rejected = Arrays.asList(
                null,
                "Bearer a.b.c",
                "Basic dXNlcjpwYXNz",
                "Bearer " + TestJwt.issuer(TestJwt.properties(), Clock.systemUTC()).issue(userId).value(),
                "Bearer " + expiredToken(userId),
                "Bearer " + tokenWithIssuer(userId, "someone-else"),
                "Bearer " + valid.substring(0, valid.lastIndexOf('.') + 1),
                "Bearer " + accessTokenIssuer.issue(newUserId()).value());

        // 2) 실행·판정: 값마다 /me를 호출해 모두 401 UNAUTHORIZED인지 본다
        for (String authorization : rejected) {
            AuthApi.Response response = api.me(authorization);
            assertThat(response.status()).as("%s", authorization).isEqualTo(401);
            assertThat(response.code()).as("%s", authorization).isEqualTo("UNAUTHORIZED");
        }
    }

    // --- refresh

    /**
     * refresh가 토큰을 회전시키고, 이미 쓴 토큰을 다시 쓰면(탈취 의심) 401과 쿠키 삭제 후
     * 그 사용자의 모든 refresh 토큰(새 토큰, 다른 기기 포함)이 무효가 되는지 확인한다.
     * 탈취된 토큰을 재사용해도 공격자·정상 사용자 중 한쪽만 막히거나 둘 다 살아남는 결함을 막는다.
     */
    @Test
    void refreshRotatesAndReuseRevokesEveryTokenOfTheUser() throws Exception {
        // 1) 준비: 같은 사용자의 두 기기(first, otherDevice)가 각각 로그인한다
        String email = AuthApi.newEmail();
        String first = api.signupAndLogin(email).refreshCookie();
        String otherDevice = api.login(email, AuthApi.PASSWORD).refreshCookie();

        // 2) 회전: first로 refresh하면 200과 다른 새 쿠키를 받는다
        AuthApi.Response rotated = api.refresh(first);
        assertThat(rotated.status()).isEqualTo(200);
        assertThat(rotated.body().get("user").get("email").asText()).isEqualTo(email);
        String second = rotated.refreshCookie();
        assertThat(second).isNotEqualTo(first);


        // 3) 재사용 감지: 이미 쓴 first를 다시 쓰면 탈취로 보고 401이며 쿠키 삭제를 지시한다
        AuthApi.Response reuse = api.refresh(first);
        assertThat(reuse.status()).isEqualTo(401);
        assertThat(reuse.code()).isEqualTo("INVALID_REFRESH_TOKEN");
        assertThat(reuse.setCookie()).contains("Max-Age=0").contains("Path=/api/auth");


        // 4) 전부 폐기: 새 토큰(second)과 다른 기기(otherDevice)의 토큰도 더는 쓸 수 없다
        assertThat(api.refresh(second).status()).isEqualTo(401);
        assertThat(api.refresh(otherDevice).status()).isEqualTo(401);
    }

    /** 쿠키가 없거나 비었거나 모르는 값이면 401 INVALID_REFRESH_TOKEN인지 확인한다. */
    @Test
    void refreshWithoutOrWithUnknownCookieReturns401() throws Exception {
        // 1) 실행·판정: 쿠키 없음, 빈 쿠키, 모르는 값 모두 401 INVALID_REFRESH_TOKEN이어야 한다
        for (String cookie : Arrays.asList(null, "", "unknown-token")) {
            AuthApi.Response response = api.refresh(cookie);
            assertThat(response.status()).isEqualTo(401);
            assertThat(response.code()).isEqualTo("INVALID_REFRESH_TOKEN");
        }
    }

    /** 만료된 Bearer가 같이 와도 /api/auth/**는 Authorization을 무시해 refresh가 성공하는지 확인한다. Access Token 만료 직후 갱신이 막혀 로그아웃되는 결함을 막는다. */
    @Test
    void refreshSucceedsEvenWithExpiredBearerAttached() throws Exception {
        // 1) 준비·실행: 만료된 Bearer와 허용 Origin을 함께 붙여 refresh한다
        AuthApi.Response login = api.signupAndLogin(AuthApi.newEmail());
        String expired = expiredToken(login.body().get("user").get("id").asLong());
        AuthApi.Response response = api.refresh(login.refreshCookie(),
                "Authorization", "Bearer " + expired, "Origin", ALLOWED_ORIGIN);

        // 2) 판정: Authorization을 무시하므로 성공해야 한다
        assertThat(response.status()).isEqualTo(200);
    }

    // --- logout

    /**
     * logout이 204와 쿠키 삭제로 끝나고 반복·쿠키 없음에도 204(멱등)이며, 그 기기 토큰만 죽이고 다른 기기는 유지하는지 확인한다.
     * 재시도 시 오류가 나거나 로그아웃이 다른 기기까지 끊는 결함을 막는다.
     */
    @Test
    void logoutIsIdempotentAndKillsOnlyThatSession() throws Exception {
        // 1) 준비: 같은 사용자의 두 기기가 로그인한다
        String email = AuthApi.newEmail();
        String cookie = api.signupAndLogin(email).refreshCookie();
        String otherDevice = api.login(email, AuthApi.PASSWORD).refreshCookie();

        // 2) 로그아웃과 멱등성: 204와 쿠키 삭제, 같은 쿠키·쿠키 없음으로 다시 불러도 204이다
        AuthApi.Response first = api.logout(cookie);
        assertThat(first.status()).isEqualTo(204);
        assertThat(first.setCookie()).startsWith(AuthApi.COOKIE_NAME + "=;").contains("Max-Age=0");
        assertThat(api.logout(cookie).status()).isEqualTo(204);
        assertThat(api.logout(null).status()).isEqualTo(204);


        // 3) 영향 범위: 로그아웃한 기기만 죽고 다른 기기는 refresh가 계속 된다
        AuthApi.Response other = api.refresh(otherDevice);
        assertThat(other.status()).isEqualTo(200);
        assertThat(api.refresh(cookie).status()).isEqualTo(401);
    }

    // --- origin

    /**
     * 허용되지 않은 Origin의 refresh·logout이 403 FORBIDDEN_ORIGIN이고 쿠키·토큰 상태에 부작용이 없는지 확인한다.
     * 다른 사이트가 사용자의 쿠키로 토큰을 회전시키거나 로그아웃시키는 CSRF 결함을 막는다.
     * 판정: 거부 뒤 같은 쿠키가 허용 origin에서는 여전히 200이어야 한다(거부 요청이 토큰을 소모하지 않음).
     */
    @ParameterizedTest
    @ValueSource(strings = {"http://evil.example", "http://localhost:5174", "null"})
    void refreshAndLogoutRejectForeignOriginWithoutSideEffects(String origin) throws Exception {
        // 1) 준비: 로그인해 refresh 쿠키를 얻는다
        String cookie = api.signupAndLogin(AuthApi.newEmail()).refreshCookie();

        // 2) 거부 확인: 비허용 Origin의 refresh·logout이 403 FORBIDDEN_ORIGIN이고 쿠키 변경이 없다
        for (AuthApi.Response response : List.of(
                api.refresh(cookie, "Origin", origin), api.logout(cookie, "Origin", origin))) {
            assertThat(response.status()).isEqualTo(403);
            assertThat(response.code()).isEqualTo("FORBIDDEN_ORIGIN");
            assertThat(response.setCookie()).isNull();
        }

        // 3) 부작용 없음 확인: 같은 쿠키가 허용 Origin에서는 여전히 유효하다(거부 요청이 토큰을 쓰거나 폐기하지 않음)
        assertThat(api.refresh(cookie, "Origin", ALLOWED_ORIGIN).status()).isEqualTo(200);
    }

    /** /api/auth/refres%68 처럼 경로를 퍼센트 인코딩해도 Origin 검사를 우회하지 못하는지 확인한다. 필터의 경로 매칭이 인코딩 전 문자열에만 걸리는 결함을 막는다. */
    @Test
    void percentEncodedPathDoesNotBypassOriginCheck() throws Exception {
        // 1) 준비·기준선: 로그인하고, 일반 경로에서 비허용 Origin이 403임을 먼저 확인한다
        String cookie = api.signupAndLogin(AuthApi.newEmail()).refreshCookie();
        AuthApi.Response response = api.logout(null, "Origin", "http://evil.example");
        assertThat(response.status()).isEqualTo(403);

        // 2) 우회 시도: 경로의 마지막 글자 h를 %68로 인코딩해 필터의 경로 매칭을 피할 수 있는지 본다
        java.net.http.HttpRequest encoded = java.net.http.HttpRequest
                .newBuilder(java.net.URI.create("http://localhost:" + port + "/api/auth/refres%68"))
                .header("Origin", "http://evil.example")
                .header("Cookie", AuthApi.COOKIE_NAME + "=" + cookie)
                .POST(java.net.http.HttpRequest.BodyPublishers.noBody())
                .build();
        assertThat(java.net.http.HttpClient.newHttpClient()
                .send(encoded, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(403);

        // 3) 판정: 우회 요청은 403이고 토큰은 소모되지 않아 쿠키는 여전히 유효하다
        assertThat(api.refresh(cookie).status()).isEqualTo(200);
    }

    /** 1시간 전 시계로 서명한, 이미 만료된 Access Token. */
    private String expiredToken(long userId) {
        // 1) 만료 토큰 생성: 시계를 1시간 앞당긴 발급기로 서명해, 서명은 유효하지만 이미 만료된 토큰을 만든다
        Clock past = Clock.offset(Clock.systemUTC(), Duration.ofHours(-1));
        return new AccessTokenIssuer(jwtEncoder, jwtProperties, past).issue(userId).value();
    }

    /** 서명키는 같지만 issuer만 다른 토큰. issuer 검증이 빠진 결함을 잡는다. */
    private String tokenWithIssuer(long userId, String issuer) {
        // 1) issuer만 변경: 같은 키로 서명하되 issuer 설정만 다르게 한 발급기로 토큰을 만든다
        JwtProperties other = new JwtProperties(jwtProperties.secret(), jwtProperties.allowEphemeralSecret(), issuer,
                jwtProperties.accessTokenTtl(), jwtProperties.refreshTokenTtl());
        return new AccessTokenIssuer(jwtEncoder, other, Clock.systemUTC()).issue(userId).value();
    }
}
