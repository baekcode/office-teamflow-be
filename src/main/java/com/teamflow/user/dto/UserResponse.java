package com.teamflow.user.dto;

import com.teamflow.user.domain.User;

/** 사용자 응답 DTO. 비밀번호 해시 같은 내부 값은 담지 않는다. */
public record UserResponse(Long id, String email, String name) {

    /** 엔티티를 응답 DTO로 바꾼다. */
    public static UserResponse from(User user) {
        // 1) 노출 필드 선택: 보안상 비밀번호 해시·생성 시각 같은 내부 값은 빼고 id, email, name만 담는다
        return new UserResponse(user.getId(), user.getEmail(), user.getName());
    }
}
