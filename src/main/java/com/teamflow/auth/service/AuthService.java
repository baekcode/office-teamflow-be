package com.teamflow.auth.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.teamflow.auth.domain.RefreshToken;
import com.teamflow.auth.dto.LoginRequest;
import com.teamflow.auth.dto.SignupRequest;
import com.teamflow.auth.dto.TokenResponse;
import com.teamflow.auth.repository.RefreshTokenRepository;
import com.teamflow.auth.token.AccessTokenIssuer;
import com.teamflow.auth.token.RefreshTokenCodec;
import com.teamflow.global.error.BusinessException;
import com.teamflow.global.error.ErrorCode;
import com.teamflow.global.security.JwtProperties;
import com.teamflow.user.domain.User;
import com.teamflow.user.dto.UserResponse;
import com.teamflow.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가입·로그인·refresh rotation·로그아웃.
 * <p>동시성
 * <ul>
 *   <li>같은 이메일 동시 가입: DB 유니크 제약(uk_users_email)이 최종 판정. 위반은 409 EMAIL_ALREADY_EXISTS.</li>
 *   <li>같은 refresh 토큰 동시 사용: 조건부 UPDATE 한 문장(revokeIfActive)으로 폐기를 선점한 한 요청만 성공.</li>
 *   <li>같은 사용자의 refresh·logout·재사용 감지: 폐기 전에 사용자 행을 잠가(findByIdForUpdate) 한 줄로 실행. 커밋 전 새 토큰이 logout 폐기에서 빠지지 않는다.</li>
 * </ul>
 * 비밀번호 해시(PBKDF2)는 느리므로 트랜잭션 밖에서 계산해 DB 연결을 오래 잡지 않는다.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AccessTokenIssuer accessTokenIssuer;
    private final RefreshTokenCodec refreshTokenCodec;
    private final JwtProperties jwtProperties;
    private final Clock clock;
    /** 없는 이메일로 로그인할 때도 같은 비용의 해시 비교를 해서 응답 시간으로 가입 여부가 드러나지 않게 한다. */
    private final String dummyPasswordHash;

    /** 의존성을 주입받고, 없는 이메일 로그인 때 쓸 더미 해시를 한 번 만들어 둔다. */
    public AuthService(UserRepository userRepository, RefreshTokenRepository refreshTokenRepository,
                       PasswordEncoder passwordEncoder, AccessTokenIssuer accessTokenIssuer,
                       RefreshTokenCodec refreshTokenCodec, JwtProperties jwtProperties, Clock clock) {
        // 1) 의존성 보관
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.accessTokenIssuer = accessTokenIssuer;
        this.refreshTokenCodec = refreshTokenCodec;
        this.jwtProperties = jwtProperties;
        this.clock = clock;

        // 2) 더미 해시: 없는 이메일 로그인 때 비교할 값을 한 번만 만든다. 매번 만들면 그 비용 차이로 가입 여부가 드러난다
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /**
     * 회원가입. 이메일은 정규화(공백 제거, 소문자)해서 저장한다.
     * 트랜잭션을 걸지 않는다: 느린 비밀번호 해시를 계산하는 동안 DB 연결을 잡지 않기 위해서다.
     * saveAndFlush가 자체 트랜잭션에서 INSERT를 바로 실행하므로 유니크 위반이 이 메서드 안에서 드러난다.
     */
    public UserResponse signup(SignupRequest request) {
        // 1) 빠른 중복 확인: 대부분의 중복 가입을 해시 계산 전에 걸러낸다
        String email = User.normalizeEmail(request.email());
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }

        // 2) 저장: 동시 가입은 둘 다 1)을 통과할 수 있으므로 유니크 제약 위반을 409로 바꿔 최종 판정한다
        String passwordHash = passwordEncoder.encode(request.password());
        try {
            User saved = userRepository.saveAndFlush(
                    new User(email, passwordHash, request.name(), clock.instant()));
            return UserResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
    }

    /**
     * 로그인. 성공하면 새 family(새 로그인)로 access·refresh 토큰을 발급한다.
     * 사용자가 없어도 더미 해시로 비교해, 응답 시간으로 가입 여부를 알 수 없게 한다.
     */
    public IssuedTokens login(LoginRequest request) {
        // 1) 자격 확인: 사용자가 없어도 더미 해시와 비교해, 응답 시간 차이로 가입 여부가 드러나지 않게 한다
        Optional<User> found = userRepository.findByEmail(User.normalizeEmail(request.email()));
        String hash = found.map(User::getPasswordHash).orElse(dummyPasswordHash);
        boolean matches = passwordEncoder.matches(request.password(), hash);
        if (found.isEmpty() || !matches) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }

        // 2) 발급: 새 로그인이므로 새 family로 시작한다
        return issueTokens(found.get(), UUID.randomUUID().toString(), clock.instant());
    }

    /**
     * refresh 토큰 rotation과 재사용 감지. 실패도 예외 대신 {@link RefreshResult}로 돌려준다.
     */
    @Transactional
    public RefreshResult refresh(String rawRefreshToken) {
        // 1) 입력 확인: 쿠키가 없거나 비면 실패. 컨트롤러가 401 + 쿠키 삭제로 응답한다.
        //    DB에는 SHA-256 해시만 있으므로 해시로 찾고, 만료 판정과 폐기 시각에는 같은 now를 쓴다
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return new RefreshResult.Failure(false);
        }
        String tokenHash = refreshTokenCodec.hash(rawRefreshToken);
        Instant now = clock.instant();

        // 2) 사용자 행 잠금: 토큰 주인을 찾아 SELECT ... FOR UPDATE로 잠근다(DB에 없는 토큰이면 단순 실패).
        //    아직 없는 새 토큰 행은 잠글 수 없으므로, 같은 사용자의 refresh·logout·재사용 감지를 사용자 행에서 한 줄로 세운다(결함 ③).
        //    user는 LAZY 프록시라 id만 꺼낼 때는 users 조회가 나가지 않는다
        Optional<RefreshToken> found = refreshTokenRepository.findByTokenHash(tokenHash);
        if (found.isEmpty()) {
            return new RefreshResult.Failure(false);
        }
        Long userId = found.get().getUser().getId();
        userRepository.findByIdForUpdate(userId);

        // 3) rotation: 조건부 UPDATE 한 문장으로 폐기를 선점한 요청만 같은 family로 새 토큰을 받는다.
        //    폐기와 새 토큰 저장은 같은 트랜잭션이라 함께 커밋/롤백된다. clearAutomatically 뒤라 다시 읽은 행은 최신 값이다
        if (refreshTokenRepository.revokeIfActive(tokenHash, now) == 1) {
            RefreshToken used = refreshTokenRepository.findByTokenHash(tokenHash).orElseThrow();
            return new RefreshResult.Success(issueTokens(used.getUser(), used.getFamilyId(), now));
        }

        // 4) 재사용 감지: 이미 폐기된 토큰이 다시 오면 탈취로 보고 그 사용자의 살아 있는 토큰을 전부 폐기한다. 2)에서 잡은 잠금 안에서 실행된다.
        //    잠금 대기 전 값일 수 있어 토큰을 다시 읽는다. 예외 대신 값으로 돌려줘야 전부 폐기가 롤백되지 않는다. 로그에 토큰 값은 남기지 않는다
        Optional<RefreshToken> existing = refreshTokenRepository.findByTokenHash(tokenHash);
        if (existing.isPresent() && existing.get().isRevoked()) {
            int revoked = refreshTokenRepository.revokeAllActiveByUserId(userId, now);
            log.warn("Refresh token reuse detected for userId={}; revoked {} active token(s)", userId, revoked);
            return new RefreshResult.Failure(true);
        }

        // 5) 그 밖(만료된 토큰): 단순 실패
        return new RefreshResult.Failure(false);
    }

    /**
     * 그 로그인(family)의 살아 있는 토큰만 폐기한다(다른 기기 로그인은 유지).
     * 여러 번 호출해도 결과가 같고, 토큰이 없거나 모르는 값이어도 성공으로 본다.
     */
    @Transactional
    public void logout(String rawRefreshToken) {
        // 1) 입력 확인: 쿠키가 없으면 할 일이 없다
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        Instant now = clock.instant();

        // 2) 사용자 행 잠금 후 family 폐기: refresh와 같은 잠금을 먼저 잡으므로, 진행 중인 refresh가 커밋한 새 토큰까지 함께 폐기된다.
        //    revoked_at IS NULL 조건이라 여러 번 실행해도 결과가 같다
        refreshTokenRepository.findByTokenHash(refreshTokenCodec.hash(rawRefreshToken)).ifPresent(token -> {
            userRepository.findByIdForUpdate(token.getUser().getId());
            refreshTokenRepository.revokeFamily(token.getFamilyId(), now);
        });
    }

    /**
     * refresh 토큰(원문은 반환, 해시는 저장)과 access 토큰을 함께 발급한다.
     * refresh에서 호출될 때는 바깥 @Transactional 안에서 실행돼, 이전 토큰 폐기와 새 토큰 저장이 함께 커밋된다.
     */
    private IssuedTokens issueTokens(User user, String familyId, Instant now) {
        // 1) refresh 토큰 저장: 원문은 쿠키로만 돌려주고 DB에는 해시만 남긴다. 같은 familyId로 이어 붙여 재사용 감지 범위를 만든다
        String rawRefresh = refreshTokenCodec.generate();
        refreshTokenRepository.save(new RefreshToken(user, refreshTokenCodec.hash(rawRefresh), familyId,
                now.plus(jwtProperties.refreshTokenTtl()), now));

        // 2) access 토큰과 응답 조립: 사용자 id를 sub로 한 JWT와 사용자 DTO를 함께 담는다
        AccessTokenIssuer.IssuedAccessToken access = accessTokenIssuer.issue(user.getId());
        TokenResponse body = TokenResponse.bearer(access.value(), access.expiresInSeconds(), UserResponse.from(user));
        return new IssuedTokens(body, rawRefresh);
    }
}
