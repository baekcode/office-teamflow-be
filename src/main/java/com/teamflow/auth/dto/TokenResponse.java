package com.teamflow.auth.dto;

import com.teamflow.user.dto.UserResponse;

/**
 * 로그인·refresh 성공 응답 본문.
 * refresh 토큰은 본문에 넣지 않고 HttpOnly 쿠키로만 보낸다(스크립트로 읽을 수 없게).
 * expiresIn은 access 토큰의 남은 초다.
 */
public record TokenResponse(String accessToken, String tokenType, long expiresIn, UserResponse user) {

    public static final String BEARER = "Bearer";

    /** tokenType이 항상 "Bearer"인 응답을 만든다. */
    public static TokenResponse bearer(String accessToken, long expiresIn, UserResponse user) {
        // 1) Bearer 응답: tokenType은 항상 Bearer로 고정해 클라이언트가 Authorization 헤더를 같은 형식으로 만들게 한다
        return new TokenResponse(accessToken, BEARER, expiresIn, user);
    }
}
