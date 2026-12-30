package com.teamflow.user.controller;

import com.teamflow.global.security.AuthenticatedUser;
import com.teamflow.user.dto.UserResponse;
import com.teamflow.user.service.UserService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** /api/users. 인증된 사용자 정보 API. */
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    /** 사용자 서비스를 주입받는다. */
    public UserController(UserService userService) {
        this.userService = userService;
    }

    /** 현재 로그인한 사용자 정보. access 토큰의 sub(userId)로 찾는다. */
    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        // 1) 내 정보: 요청 본문이 아니라 검증된 JWT의 sub로만 사용자를 정해 남의 정보를 조회할 수 없게 한다
        return userService.getUser(AuthenticatedUser.userId(jwt));
    }
}
