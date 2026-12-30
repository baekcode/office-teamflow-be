package com.teamflow.user.repository;

import java.util.Optional;

import com.teamflow.user.domain.User;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

/** users 저장소. */
public interface UserRepository extends JpaRepository<User, Long> {

    /** email은 {@link User#normalizeEmail(String)}로 정규화한 값을 넘긴다. */
    Optional<User> findByEmail(String email);

    /** 가입 전 빠른 중복 확인. 동시 가입은 이 확인을 둘 다 통과할 수 있으므로 최종 판정은 유니크 제약이 한다. */
    boolean existsByEmail(String email);

    /**
     * 사용자 행을 {@code SELECT ... FOR UPDATE}로 잠그고 읽는다. 잠금은 트랜잭션이 끝날 때 풀린다.
     * 같은 사용자의 refresh·logout·재사용 감지를 한 줄로 세우는 데 쓴다. 호출부에 트랜잭션이 있어야 한다.
     * 잠금 대기 상한은 3초다. 힌트는 힌트를 지원하는 DB용이고, H2는 힌트를 무시하므로 datasource URL의 LOCK_TIMEOUT=3000으로 맞춘다.
     * 상한을 넘기면 {@link org.springframework.dao.PessimisticLockingFailureException}이 난다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"))
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);
}
