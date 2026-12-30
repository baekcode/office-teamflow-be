package com.teamflow.auth.service;

import com.teamflow.auth.dto.TokenResponse;

/** 응답 본문(TokenResponse)과 쿠키에 넣을 refresh 토큰 원문. 원문은 쿠키로만 내보낸다. */
public record IssuedTokens(TokenResponse body, String refreshToken) {
}
