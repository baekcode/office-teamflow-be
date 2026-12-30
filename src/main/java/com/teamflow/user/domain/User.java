package com.teamflow.user.domain;

import java.time.Instant;
import java.util.Locale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** 사용자 엔티티(users 테이블). 이메일 유니크 제약(uk_users_email)이 동시 가입의 최종 판정자다. */
@Entity
@Table(name = "users", uniqueConstraints = @UniqueConstraint(name = "uk_users_email", columnNames = "email"))
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 255)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(nullable = false, length = 50)
    private String name;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** JPA 전용 기본 생성자. */
    protected User() {
    }

    /** 새 사용자. 이메일은 정규화하고 이름은 앞뒤 공백을 지운다. 비밀번호는 해시만 받는다. */
    public User(String email, String passwordHash, String name, Instant createdAt) {
        // 1) 정규화 저장: 이메일은 소문자·공백 제거, 이름은 앞뒤 공백 제거로 저장해 같은 사람이 다른 값으로 두 번 가입하지 못하게 한다
        this.email = normalizeEmail(email);
        this.passwordHash = passwordHash;
        this.name = name.strip();
        this.createdAt = createdAt;
    }

    /** 이메일은 앞뒤 공백을 지우고 소문자로 저장·조회한다. */
    public static String normalizeEmail(String email) {
        // 1) 이메일 정규화: 앞뒤 공백을 없애고 로케일 영향 없이 소문자로 바꾼다(유니크 제약 비교 기준)
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    /** PK. */
    public Long getId() {
        return id;
    }

    /** 정규화된 이메일. */
    public String getEmail() {
        return email;
    }

    /** 비밀번호 해시({id}hash 형식). 응답 DTO로 내보내지 않는다. */
    public String getPasswordHash() {
        return passwordHash;
    }

    /** 표시 이름. */
    public String getName() {
        return name;
    }

    /** 가입 시각. */
    public Instant getCreatedAt() {
        return createdAt;
    }
}
