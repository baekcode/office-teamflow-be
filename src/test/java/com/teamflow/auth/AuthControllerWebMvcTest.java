package com.teamflow.auth;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;

import com.teamflow.auth.controller.AuthController;
import com.teamflow.auth.controller.RefreshCookieFactory;
import com.teamflow.auth.dto.TokenResponse;
import com.teamflow.auth.service.AuthService;
import com.teamflow.auth.service.IssuedTokens;
import com.teamflow.auth.service.RefreshResult;
import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.global.config.ClockConfig;
import com.teamflow.global.config.TeamflowProperties;
import com.teamflow.global.security.AuthProperties;
import com.teamflow.global.security.JwtProperties;
import com.teamflow.global.error.BusinessException;
import com.teamflow.global.error.ErrorCode;
import com.teamflow.global.error.ErrorResponseWriter;
import com.teamflow.global.security.JwtConfig;
import com.teamflow.global.security.SecurityConfig;
import com.teamflow.user.controller.UserController;
import com.teamflow.user.dto.UserResponse;
import com.teamflow.user.service.UserService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 인증·사용자 API의 HTTP 계약(상태 코드, 오류 code, 쿠키 속성, CORS, Origin 검사)을 검증하는 웹 슬라이스 테스트.
 * 서비스는 목으로 바꾸고, 보안 필터 체인과 JWT 검증은 실제 설정을 쓴다.
 */
@WebMvcTest(controllers = {AuthController.class, UserController.class})
@ActiveProfiles("test")
@Import({SecurityConfig.class, JwtConfig.class, ClockConfig.class, ErrorResponseWriter.class,
        RefreshCookieFactory.class, AccessTokenIssuer.class, AuthControllerWebMvcTest.Props.class})
class AuthControllerWebMvcTest {

    /** 슬라이스 테스트에서는 @ConfigurationPropertiesScan이 동작하지 않으므로 직접 등록한다. */
    @EnableConfigurationProperties({TeamflowProperties.class, JwtProperties.class, AuthProperties.class})
    static class Props {
    }

    static final String ALLOWED_ORIGIN = "http://localhost:5173";
    static final UserResponse ALICE = new UserResponse(1L, "alice@example.com", "Alice");

    @Autowired
    MockMvc mvc;
    @Autowired
    AccessTokenIssuer accessTokenIssuer;
    @Autowired
    Clock clock;

    @MockitoBean
    AuthService authService;
    @MockitoBean
    UserService userService;

    /** 목 서비스가 돌려줄 발급 결과(access-jwt와 지정한 refresh 원문). */
    private static IssuedTokens tokens(String refresh) {
        // 1) 고정 토큰 묶음: 컨트롤러 응답 형태만 보려고 access 값·수명·사용자를 고정한다
        return new IssuedTokens(TokenResponse.bearer("access-jwt", 900, ALICE), refresh);
    }

    // ---- signup ----

    /** 가입 성공은 201이고, 응답에 비밀번호 해시가 없다. */
    @Test
    void signupReturns201WithUser() throws Exception {
        // 1) 준비: 서비스는 가입된 사용자 DTO를 돌려준다
        when(authService.signup(any())).thenReturn(ALICE);

        // 2) 실행·판정: 201과 사용자 필드가 오고, 비밀번호 해시는 응답에 없다
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"password123\",\"name\":\"Alice\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.name").value("Alice"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    /** 형식이 틀린 세 필드가 모두 fieldErrors에 담기고 서비스는 호출되지 않는다. */
    @Test
    void signupValidationFailureListsFields() throws Exception {
        // 1) 실행·판정: 형식이 틀린 세 필드가 모두 fieldErrors에 담기고, 검증에서 막혀 서비스는 호출되지 않는다
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"password\":\"short\",\"name\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors.length()").value(3))
                .andExpect(jsonPath("$.fieldErrors[?(@.field=='email')]").exists())
                .andExpect(jsonPath("$.fieldErrors[?(@.field=='password')]").exists())
                .andExpect(jsonPath("$.fieldErrors[?(@.field=='name')]").exists());
        verify(authService, never()).signup(any());
    }

    /** 이름 길이는 앞뒤 공백을 지운 뒤 센다(공백 포함 54자도 50자로 통과). */
    @Test
    void signupNameIsTrimmedBeforeLengthCheck() throws Exception {
        // 1) 준비: 앞뒤 공백을 붙여 50자를 넘긴 이름을 만든다
        when(authService.signup(any())).thenReturn(ALICE);
        String name = "  " + "n".repeat(50) + "  ";

        // 2) 실행·판정: 공백을 뺀 길이로 검사하므로 201이다
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@b.com\",\"password\":\"password123\",\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated());
    }

    /** 이메일 중복은 409 EMAIL_ALREADY_EXISTS. */
    @Test
    void signupDuplicateIs409() throws Exception {
        // 1) 준비: 서비스가 중복 이메일 오류를 던진다
        when(authService.signup(any())).thenThrow(new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS));

        // 2) 실행·판정: 409 EMAIL_ALREADY_EXISTS이고 fieldErrors는 비어 있다
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"password123\",\"name\":\"Alice\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"))
                .andExpect(jsonPath("$.fieldErrors").isEmpty());
    }

    /** 깨진 JSON은 400 INVALID_PAYLOAD. */
    @Test
    void malformedJsonIsInvalidPayload() throws Exception {
        // 1) 실행·판정: 깨진 JSON은 400 INVALID_PAYLOAD다
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PAYLOAD"));
    }

    // ---- login ----

    /** 로그인 응답 본문에는 refresh 토큰이 없고, 쿠키가 계약 속성(HttpOnly, SameSite=Strict, Path, Max-Age)을 갖는다. */
    @Test
    void loginReturnsTokenAndRefreshCookie() throws Exception {
        // 1) 준비: 서비스가 토큰 묶음을 돌려준다
        when(authService.login(any())).thenReturn(tokens("raw-refresh"));

        // 2) 실행·판정: 본문에는 access 토큰만 있고 refresh 토큰은 없으며, 캐시 금지와 쿠키 계약 속성이 붙는다.
        //    test 프로필은 http라 Secure가 없다
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access-jwt"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.user.email").value("alice@example.com"))
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, allOf(
                        containsString("teamflow_refresh=raw-refresh"),
                        containsString("Path=/api/auth"),
                        containsString("Max-Age=1209600"),
                        containsString("HttpOnly"),
                        containsString("SameSite=Strict"),
                        not(containsString("Secure")))));
    }

    /** 자격 증명이 틀리면 401 INVALID_CREDENTIALS. */
    @Test
    void loginBadCredentialsIs401() throws Exception {
        // 1) 준비: 서비스가 자격 증명 오류를 던진다
        when(authService.login(any())).thenThrow(new BusinessException(ErrorCode.INVALID_CREDENTIALS));

        // 2) 실행·판정: 401 INVALID_CREDENTIALS
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"nope\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    /** 빈 이메일·비밀번호는 400 VALIDATION_FAILED. */
    @Test
    void loginBlankFieldsIs400() throws Exception {
        // 1) 실행·판정: 빈 이메일·비밀번호는 서비스 전에 400 VALIDATION_FAILED다
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\" \",\"password\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    /** 쓰레기 Bearer 헤더가 붙어 있어도 로그인은 막히지 않는다(/api/auth/**는 헤더 무시). */
    @Test
    void loginIgnoresStaleBearerHeader() throws Exception {
        // 1) 준비: 로그인은 성공하게 둔다
        when(authService.login(any())).thenReturn(tokens("r"));

        // 2) 실행·판정: 깨진 Bearer 헤더가 붙어 있어도 /api/auth/**는 헤더를 무시하므로 200이다
        mvc.perform(post("/api/auth/login").header(HttpHeaders.AUTHORIZATION, "Bearer expired-or-garbage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isOk());
    }

    // ---- refresh ----

    /** refresh 성공 시 새 쿠키가 오고, 허용 origin에는 CORS 자격 증명 헤더가 붙는다. */
    @Test
    void refreshSuccessRotatesCookie() throws Exception {
        // 1) 준비: refresh가 새 토큰으로 성공한다
        when(authService.refresh("old")).thenReturn(new RefreshResult.Success(tokens("new")));

        // 2) 실행·판정: 새 쿠키가 오고, 허용 origin에는 CORS 자격 증명 헤더와 Retry-After 노출 헤더가 붙는다
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("teamflow_refresh", "old"))
                        .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access-jwt"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("teamflow_refresh=new")))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED_ORIGIN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Retry-After"));
    }

    /** 만료·위조 access 토큰이 붙어 있어도 refresh는 컨트롤러까지 간다(그렇지 않으면 토큰 갱신이 불가능하다). */
    @Test
    void refreshWithExpiredBearerHeaderStillReachesController() throws Exception {
        // 1) 준비: refresh가 성공하게 둔다
        when(authService.refresh("old")).thenReturn(new RefreshResult.Success(tokens("new")));

        // 2) 실행·판정: 깨진 Bearer 헤더가 있어도 401로 막히지 않고 200이다
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("teamflow_refresh", "old"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer garbage"))
                .andExpect(status().isOk());
    }

    /** 쿠키 없이 refresh하면 401 INVALID_REFRESH_TOKEN이고 쿠키를 지운다. */
    @Test
    void refreshFailureIs401AndClearsCookie() throws Exception {
        // 1) 준비: 쿠키가 없으면(null) 서비스는 단순 실패를 돌려준다
        when(authService.refresh(isNull())).thenReturn(new RefreshResult.Failure(false));

        // 2) 실행·판정: 401 INVALID_REFRESH_TOKEN과 쿠키 삭제(Max-Age=0)
        mvc.perform(post("/api/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE,
                        allOf(containsString("teamflow_refresh="), containsString("Max-Age=0"))));
    }

    /** 사용자 행 잠금 대기 초과는 503 TEMPORARILY_UNAVAILABLE + Retry-After이고, 토큰은 그대로라 쿠키를 지우지 않는다. */
    @Test
    void refreshLockTimeoutIs503AndKeepsCookie() throws Exception {
        // 1) 준비: 서비스가 잠금 대기 초과 예외를 던지게 한다(SQL이 담긴 메시지가 응답에 새면 안 된다)
        when(authService.refresh("old")).thenThrow(new PessimisticLockingFailureException("select ... for update"));

        // 2) 실행·판정: 503 + Retry-After: 1, 본문에 내부 메시지가 없고 Set-Cookie(쿠키 삭제)도 없다.
        //    다른 origin의 프론트가 Retry-After를 읽을 수 있게 노출 헤더에 들어 있어야 한다
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("teamflow_refresh", "old"))
                        .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Retry-After"))
                .andExpect(jsonPath("$.code").value("TEMPORARILY_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value(ErrorCode.TEMPORARILY_UNAVAILABLE.defaultMessage()))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    /** 재사용 감지 결과도 같은 401 INVALID_REFRESH_TOKEN이다. */
    @Test
    void refreshReuseIs401() throws Exception {
        // 1) 준비: 재사용 감지 실패를 돌려준다
        when(authService.refresh("stolen")).thenReturn(new RefreshResult.Failure(true));

        // 2) 실행·판정: 일반 실패와 같은 401 INVALID_REFRESH_TOKEN이라 감지 여부가 드러나지 않는다
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("teamflow_refresh", "stolen")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
    }

    /** 허용되지 않은 Origin의 refresh는 서비스에 닿기 전에 403 FORBIDDEN_ORIGIN으로 막힌다(CSRF 방어). */
    @Test
    void refreshFromForeignOriginIs403BeforeService() throws Exception {
        // 1) 실행·판정: 허용되지 않은 Origin은 필터에서 403 FORBIDDEN_ORIGIN으로 막히고 서비스까지 가지 않는다
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("teamflow_refresh", "old"))
                        .header(HttpHeaders.ORIGIN, "http://evil.example"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_ORIGIN"));
        verify(authService, never()).refresh(any());
    }

    // ---- logout ----

    /** 로그아웃은 쿠키가 없어도, 있어도 204와 쿠키 삭제다(멱등). */
    @Test
    void logoutIs204AndClearsCookieEvenWithoutCookie() throws Exception {
        // 1) 실행·판정: 쿠키가 없어도 204와 쿠키 삭제
        mvc.perform(post("/api/auth/logout"))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        // 2) 실행·판정: 쿠키가 있으면 그 값으로 서비스 logout을 부르고 역시 204다
        mvc.perform(post("/api/auth/logout").cookie(new Cookie("teamflow_refresh", "x"))
                        .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN))
                .andExpect(status().isNoContent());
        verify(authService).logout("x");
    }

    /** 허용되지 않은 Origin의 로그아웃은 403 FORBIDDEN_ORIGIN. */
    @Test
    void logoutFromForeignOriginIs403() throws Exception {
        // 1) 실행·판정: 허용되지 않은 Origin의 logout은 403 FORBIDDEN_ORIGIN
        mvc.perform(post("/api/auth/logout").header(HttpHeaders.ORIGIN, "http://evil.example"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_ORIGIN"));
    }

    /** 허용 origin의 preflight는 통과하고 allowCredentials=true다. */
    @Test
    void corsPreflightAllowsConfiguredOriginWithCredentials() throws Exception {
        // 1) 실행·판정: 허용 origin의 preflight는 200이고 자격 증명 허용 헤더가 붙는다
        mvc.perform(options("/api/auth/refresh")
                        .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type,authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED_ORIGIN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    // ---- me ----

    /** 유효한 access 토큰으로 /api/users/me를 조회한다. */
    @Test
    void meWithValidTokenReturnsUser() throws Exception {
        // 1) 준비: 사용자 1의 정보와 그 사용자의 실제 access 토큰을 만든다
        when(userService.getUser(1L)).thenReturn(ALICE);
        String token = accessTokenIssuer.issue(1L).value();

        // 2) 실행·판정: 토큰의 sub로 찾은 사용자 정보가 온다
        mvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.email").value("alice@example.com"));
    }

    /** 토큰이 없으면 401 UNAUTHORIZED JSON(기본 HTML·빈 본문이 아님). */
    @Test
    void meWithoutTokenIs401Json() throws Exception {
        // 1) 실행·판정: 토큰이 없으면 빈 401이 아니라 JSON UNAUTHORIZED다
        mvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** 위조 토큰도 401 UNAUTHORIZED JSON. */
    @Test
    void meWithInvalidTokenIs401Json() throws Exception {
        // 1) 실행·판정: JWT가 아닌 값도 JSON UNAUTHORIZED다
        mvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** 토큰은 유효해도 사용자가 없으면 401 UNAUTHORIZED. */
    @Test
    void meForDeletedUserIs401() throws Exception {
        // 1) 준비: 토큰은 유효하지만 사용자 99는 지워진 상태로 둔다
        when(userService.getUser(99L)).thenThrow(new BusinessException(ErrorCode.UNAUTHORIZED));
        String token = accessTokenIssuer.issue(99L).value();

        // 2) 실행·판정: 404가 아니라 401 UNAUTHORIZED라 클라이언트가 다시 로그인한다
        mvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** H2 콘솔이 꺼진 test 프로필에서는 콘솔 경로도 인증이 필요하다. */
    @Test
    void h2ConsoleIsNotOpenInTestProfile() throws Exception {
        // 1) 실행·판정: test 프로필은 H2 콘솔 체인이 없어 인증이 필요하다(401)
        mvc.perform(get("/h2-console"))
                .andExpect(status().isUnauthorized());
    }

}
