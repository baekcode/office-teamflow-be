package com.teamflow.auth.repository;

import java.time.Instant;
import java.util.Optional;

import com.teamflow.auth.domain.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** refresh_tokens 저장소. 폐기는 조건부 UPDATE로만 하고, 엔티티를 읽은 뒤 바꿔 저장하는 방식은 쓰지 않는다(동시 요청에서 둘 다 성공하는 것을 막기 위해). */
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    /** 해시로 토큰 행을 찾는다(token_hash는 유니크). */
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /**
     * 살아 있고 만료되지 않은 토큰을 폐기하며 사용권을 선점한다. 읽고 나서 쓰지 않고 이 한 문장이 판정한다.
     * 같은 토큰으로 동시에 요청하면 DB 행 잠금 때문에 정확히 한 요청만 1을 받고 나머지는 0을 받는다.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update RefreshToken r set r.revokedAt = :now
            where r.tokenHash = :tokenHash and r.revokedAt is null and r.expiresAt > :now
            """)
    int revokeIfActive(@Param("tokenHash") String tokenHash, @Param("now") Instant now);

    /** 재사용 감지 시 그 사용자의 살아 있는 토큰을 전부 폐기한다. 이미 폐기된 행은 건드리지 않는다(멱등). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RefreshToken r set r.revokedAt = :now where r.user.id = :userId and r.revokedAt is null")
    int revokeAllActiveByUserId(@Param("userId") Long userId, @Param("now") Instant now);

    /** 로그아웃: 같은 로그인(family)의 살아 있는 토큰을 폐기한다(멱등). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RefreshToken r set r.revokedAt = :now where r.familyId = :familyId and r.revokedAt is null")
    int revokeFamily(@Param("familyId") String familyId, @Param("now") Instant now);
}
