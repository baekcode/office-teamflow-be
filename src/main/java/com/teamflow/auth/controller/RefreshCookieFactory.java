package com.teamflow.auth.controller;

import com.teamflow.global.security.AuthProperties;
import com.teamflow.global.security.JwtProperties;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** teamflow_refresh 쿠키: HttpOnly; SameSite=Strict; Path=/api/auth; Max-Age=refresh TTL; Secure는 설정값. */
@Component
public class RefreshCookieFactory {

    public static final String COOKIE_NAME = "teamflow_refresh";
    static final String COOKIE_PATH = "/api/auth";

    private final AuthProperties authProperties;
    private final JwtProperties jwtProperties;

    /** 쿠키 Secure 여부와 refresh TTL 설정을 주입받는다. */
    public RefreshCookieFactory(AuthProperties authProperties, JwtProperties jwtProperties) {
        this.authProperties = authProperties;
        this.jwtProperties = jwtProperties;
    }

    /** 새 refresh 토큰을 담은 쿠키. Max-Age는 refresh 토큰 TTL(기본 14일)과 같다. */
    public ResponseCookie create(String rawRefreshToken) {
        // 1) 발급 쿠키: 수명은 refresh 토큰 TTL과 같게 맞춰 서버 만료와 브라우저 만료가 어긋나지 않게 한다
        return base(rawRefreshToken).maxAge(jwtProperties.refreshTokenTtl()).build();
    }

    /** 브라우저에서 refresh 쿠키를 지우는 쿠키(값 없음, Max-Age=0). 속성(Path 등)이 같아야 브라우저가 같은 쿠키로 보고 지운다. */
    public ResponseCookie clear() {
        // 1) 삭제 쿠키: 같은 이름·Path에 빈 값과 Max-Age=0을 보내야 브라우저가 기존 쿠키를 지운다
        return base("").maxAge(0).build();
    }

    /** 생성·삭제 쿠키가 공유하는 속성. HttpOnly(스크립트 접근 차단), SameSite=Strict(다른 사이트 요청에 안 붙음), Path=/api/auth(인증 API에만 전송). */
    private ResponseCookie.ResponseCookieBuilder base(String value) {
        // 1) 공통 속성: 보안상 HttpOnly(JS 접근 차단), SameSite=Strict(교차 사이트 전송 차단), Path=/api/auth(인증 API에만 전송).
        //    Secure는 local에서 http를 쓰므로 설정으로 켜고 끈다
        return ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .secure(authProperties.refreshCookieSecure())
                .sameSite("Strict")
                .path(COOKIE_PATH);
    }
}
