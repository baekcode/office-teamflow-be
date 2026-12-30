package com.teamflow.global.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;

/**
 * /api/auth/** 요청에서는 Authorization 헤더를 무시한다.
 * 프론트는 모든 API 요청에 access 토큰을 붙이는데, 만료된 토큰이 붙은 refresh/login 요청이
 * resource server 필터에서 401로 막히면 토큰 갱신 자체가 불가능해지기 때문이다.
 */
public class AuthEndpointAwareBearerTokenResolver implements BearerTokenResolver {

    private static final String AUTH_PREFIX = "/api/auth/";

    private final DefaultBearerTokenResolver delegate = new DefaultBearerTokenResolver();

    /** /api/auth/** 요청이면 토큰이 없는 것으로 보고(null), 그 밖에는 기본 방식(Authorization: Bearer)으로 꺼낸다. */
    @Override
    public String resolve(HttpServletRequest request) {
        // 1) 인증 API 제외: /api/auth/**에서는 Authorization 헤더를 읽지 않는다.
        //    만료된 access 토큰이 붙은 refresh 요청이 401로 막히면 토큰을 갱신할 방법이 없기 때문이다
        if (RefreshOriginFilter.pathWithinApplication(request).startsWith(AUTH_PREFIX)) {
            return null;
        }

        // 2) 그 밖의 경로: 기본 Bearer 해석을 그대로 쓴다
        return delegate.resolve(request);
    }
}
