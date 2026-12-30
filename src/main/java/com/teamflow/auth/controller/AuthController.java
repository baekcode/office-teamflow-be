package com.teamflow.auth.controller;

import com.teamflow.auth.dto.LoginRequest;
import com.teamflow.auth.dto.SignupRequest;
import com.teamflow.auth.dto.TokenResponse;
import com.teamflow.auth.service.AuthService;
import com.teamflow.auth.service.IssuedTokens;
import com.teamflow.auth.service.RefreshResult;
import com.teamflow.global.error.ErrorCode;
import com.teamflow.global.error.ErrorResponse;
import com.teamflow.user.dto.UserResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * /api/auth. refresh·logout의 Origin 검사는 RefreshOriginFilter가 컨트롤러 앞에서 한다.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final RefreshCookieFactory cookieFactory;

    /** 인증 서비스와 refresh 쿠키 생성기를 주입받는다. */
    public AuthController(AuthService authService, RefreshCookieFactory cookieFactory) {
        this.authService = authService;
        this.cookieFactory = cookieFactory;
    }

    /**
     * 회원가입. 성공하면 201과 가입한 사용자 정보(UserResponse)를 돌려준다.
     * 입력 검증 실패는 400 VALIDATION_FAILED, 이메일 중복은 409 EMAIL_ALREADY_EXISTS다.
     */
    @PostMapping("/signup")
    public ResponseEntity<UserResponse> signup(@Valid @RequestBody SignupRequest request) {
        // 1) 가입 응답: 새 자원을 만들었으므로 201과 사용자 DTO(비밀번호 해시 제외)를 돌려준다
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.signup(request));
    }

    /**
     * 로그인. 본문에는 access 토큰을, refresh 토큰은 HttpOnly 쿠키(Set-Cookie)로만 내려준다.
     * 이메일이 없든 비밀번호가 틀리든 같은 401 INVALID_CREDENTIALS로 응답한다(가입 여부 노출 방지).
     */
    @PostMapping("/login")
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
        return tokenResponse(authService.login(request));
    }

    /**
     * refresh 쿠키로 access 토큰을 다시 발급하고 refresh 토큰을 교체(rotation)한다.
     * 요청 본문은 없고 쿠키만 쓴다. 실패하면 401 INVALID_REFRESH_TOKEN과 함께 쿠키를 지운다.
     */
    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(
            @CookieValue(name = RefreshCookieFactory.COOKIE_NAME, required = false) String refreshToken) {
        // 1) 성공: 새 access 토큰 본문과 새 refresh 쿠키로 응답한다
        RefreshResult result = authService.refresh(refreshToken);
        if (result instanceof RefreshResult.Success success) {
            return tokenResponse(success.tokens());
        }

        // 2) 실패: 쿠키를 지워 클라이언트가 같은 토큰을 다시 보내지 않게 한다
        return ResponseEntity.status(ErrorCode.INVALID_REFRESH_TOKEN.status())
                .header(HttpHeaders.SET_COOKIE, cookieFactory.clear().toString())
                .cacheControl(CacheControl.noStore())
                .body(ErrorResponse.of(ErrorCode.INVALID_REFRESH_TOKEN));
    }

    /** 로그아웃. 쿠키가 없거나 모르는 값이어도 항상 204와 쿠키 삭제로 응답한다(멱등). */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = RefreshCookieFactory.COOKIE_NAME, required = false) String refreshToken) {
        // 1) 폐기: 쿠키가 없거나 모르는 값이어도 서비스는 조용히 넘어간다(멱등)
        authService.logout(refreshToken);

        // 2) 응답: 결과와 상관없이 204와 쿠키 삭제로 응답해 브라우저에 토큰이 남지 않게 한다
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookieFactory.clear().toString())
                .build();
    }

    /** 토큰 발급 성공 응답을 만든다: 본문 TokenResponse + 새 refresh 쿠키 + Cache-Control: no-store(토큰이 캐시에 남지 않게). */
    private ResponseEntity<TokenResponse> tokenResponse(IssuedTokens tokens) {
        // 1) 토큰 응답: refresh 토큰은 본문이 아니라 HttpOnly 쿠키로만 보내고(XSS 대비),
        //    access 토큰 본문은 캐시되지 않게 no-store를 붙인다
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookieFactory.create(tokens.refreshToken()).toString())
                .cacheControl(CacheControl.noStore())
                .body(tokens.body());
    }
}
