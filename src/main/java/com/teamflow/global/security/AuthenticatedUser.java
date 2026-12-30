package com.teamflow.global.security;

import com.teamflow.global.error.BusinessException;
import com.teamflow.global.error.ErrorCode;
import org.springframework.security.oauth2.jwt.Jwt;

/** 인증된 JWT에서 userId(sub)를 꺼낸다. */
public final class AuthenticatedUser {

    /** 정적 메서드만 쓰는 유틸리티 클래스다. */
    private AuthenticatedUser() {
    }

    /** JWT의 sub를 userId(Long)로 바꾼다. 없거나 숫자가 아니면 401 UNAUTHORIZED. */
    public static Long userId(Jwt jwt) {
        // 1) sub 확인: 디코더가 sub를 검증하지만, 없거나 숫자가 아니면 500 대신 401 UNAUTHORIZED로 끝낸다
        if (jwt == null || jwt.getSubject() == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        try {
            return Long.valueOf(jwt.getSubject());
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
    }
}
