package com.teamflow.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import com.teamflow.auth.domain.RefreshToken;
import com.teamflow.auth.repository.RefreshTokenRepository;
import com.teamflow.auth.service.AuthService;
import com.teamflow.auth.service.RefreshResult;
import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.auth.token.RefreshTokenCodec;
import com.teamflow.support.TestJwt;
import com.teamflow.user.domain.User;
import com.teamflow.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 결함 ③ 회귀: refresh·logout·재사용 감지가 토큰 폐기 UPDATE보다 먼저 사용자 행을 잠그는지 호출 순서로 검증한다.
 * 실제 경합 재현은 qa의 통합 테스트가 맡고, 여기서는 순서 계약만 빠르게 확인한다.
 */
class AuthServiceLockOrderTest {

    static final Long USER_ID = 7L;
    static final String RAW = "raw-refresh-token";
    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    UserRepository userRepository;
    RefreshTokenRepository refreshTokenRepository;
    RefreshTokenCodec codec = new RefreshTokenCodec();
    String hash = codec.hash(RAW);
    RefreshToken token;
    AuthService authService;

    /** 저장소는 목, 토큰 주인은 id=7인 사용자로 맞춘다. */
    @BeforeEach
    void setUp() {
        // 1) 협력 객체 목: 저장소·인코더·발급기를 목으로 두고, 발급기는 id=7 사용자에게 고정 access 토큰을 준다
        userRepository = mock(UserRepository.class);
        refreshTokenRepository = mock(RefreshTokenRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(anyString())).thenReturn("dummy");
        AccessTokenIssuer issuer = mock(AccessTokenIssuer.class);
        when(issuer.issue(USER_ID)).thenReturn(new AccessTokenIssuer.IssuedAccessToken("access", 900));

        // 2) 토큰 주인: 토큰 해시로 찾으면 id=7 사용자의 family-1 토큰이 나오게 한다
        User user = mock(User.class);
        when(user.getId()).thenReturn(USER_ID);
        token = mock(RefreshToken.class);
        when(token.getUser()).thenReturn(user);
        when(token.getFamilyId()).thenReturn("family-1");
        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(token));

        // 3) 서비스 조립: 시계를 고정해 폐기 시각(NOW)을 인자로 정확히 검증할 수 있게 한다
        authService = new AuthService(userRepository, refreshTokenRepository, encoder, issuer, codec,
                TestJwt.properties(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** rotation 성공 경로: 잠금 → 폐기 UPDATE → 새 토큰 저장 순서. */
    @Test
    void refreshLocksUserBeforeRevokingAndIssuing() {
        // 1) 준비: 폐기 UPDATE가 1행을 바꿔 rotation이 성공하게 한다
        when(refreshTokenRepository.revokeIfActive(hash, NOW)).thenReturn(1);

        // 2) 실행
        RefreshResult result = authService.refresh(RAW);

        // 3) 판정: 성공이고, 잠금 → 폐기 UPDATE → 새 토큰 저장 순서로 호출됐다
        assertThat(result).isInstanceOf(RefreshResult.Success.class);
        InOrder order = inOrder(userRepository, refreshTokenRepository);
        order.verify(userRepository).findByIdForUpdate(USER_ID);
        order.verify(refreshTokenRepository).revokeIfActive(hash, NOW);
        order.verify(refreshTokenRepository).save(any(RefreshToken.class));
    }

    /** 재사용 감지 경로: 전부 폐기(revokeAllActiveByUserId)도 잠금 뒤에 실행된다. */
    @Test
    void reuseDetectionRevokesAllAfterLock() {
        // 1) 준비: 폐기 UPDATE는 0행, 다시 읽은 토큰은 이미 폐기된 상태(재사용)로 둔다
        when(refreshTokenRepository.revokeIfActive(hash, NOW)).thenReturn(0);
        when(token.isRevoked()).thenReturn(true);

        // 2) 실행
        RefreshResult result = authService.refresh(RAW);

        // 3) 판정: 재사용 감지 실패이고, 전부 폐기도 잠금 뒤에 실행됐다
        assertThat(result).isEqualTo(new RefreshResult.Failure(true));
        InOrder order = inOrder(userRepository, refreshTokenRepository);
        order.verify(userRepository).findByIdForUpdate(USER_ID);
        order.verify(refreshTokenRepository).revokeIfActive(hash, NOW);
        order.verify(refreshTokenRepository).revokeAllActiveByUserId(USER_ID, NOW);
    }

    /** 모르는 토큰이면 잠글 사용자가 없으므로 잠금도 폐기 UPDATE도 하지 않는다. */
    @Test
    void unknownTokenSkipsLockAndUpdate() {
        // 1) 준비: DB에 없는 토큰으로 만든다
        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.empty());

        // 2) 실행·판정: 단순 실패이고, 잠글 사용자가 없으니 잠금도 폐기 UPDATE도 하지 않는다
        assertThat(authService.refresh(RAW)).isEqualTo(new RefreshResult.Failure(false));
        verify(userRepository, never()).findByIdForUpdate(any());
        verify(refreshTokenRepository, never()).revokeIfActive(anyString(), any());
    }

    /** logout: 잠금 → family 폐기 순서. */
    @Test
    void logoutLocksUserBeforeRevokingFamily() {
        // 1) 실행
        authService.logout(RAW);

        // 2) 판정: 잠금 → family 폐기 순서
        InOrder order = inOrder(userRepository, refreshTokenRepository);
        order.verify(userRepository).findByIdForUpdate(USER_ID);
        order.verify(refreshTokenRepository).revokeFamily(eq("family-1"), eq(NOW));
    }
}
