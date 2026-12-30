package com.teamflow.user.service;

import com.teamflow.global.error.BusinessException;
import com.teamflow.global.error.ErrorCode;
import com.teamflow.user.dto.UserResponse;
import com.teamflow.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자 조회 서비스. */
@Service
public class UserService {

    private final UserRepository userRepository;

    /** 사용자 저장소를 주입받는다. */
    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /** 토큰은 유효하지만 사용자가 없어진 경우도 401로 본다(토큰 주체가 더 이상 존재하지 않음). */
    @Transactional(readOnly = true)
    public UserResponse getUser(Long userId) {
        // 1) 조회: 토큰은 유효한데 사용자가 지워졌으면 404가 아니라 401로 보내 클라이언트가 다시 로그인하게 한다
        return userRepository.findById(userId)
                .map(UserResponse::from)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
    }
}
