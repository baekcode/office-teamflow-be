package com.teamflow.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 로그인 요청 본문. 둘 다 공백이면 400 VALIDATION_FAILED다.
 * 형식 검사는 하지 않는다. 틀린 값은 로그인 실패(401)로 처리해 가입 여부를 드러내지 않는다.
 */
public record LoginRequest(@NotBlank String email, @NotBlank String password) {
}
