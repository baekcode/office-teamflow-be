package com.teamflow.auth.domain;

import java.time.Instant;

import com.teamflow.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Refresh 토큰. 원문은 저장하지 않고 SHA-256 해시만 저장한다.
 * 같은 로그인에서 rotation으로 이어진 토큰은 같은 familyId를 갖는다.
 * revokedAt이 null이면 살아 있는 토큰이다. 폐기는 조건부 UPDATE 한 문장으로만 한다(RefreshTokenRepository).
 */
@Entity
@Table(name = "refresh_tokens",
        uniqueConstraints = @UniqueConstraint(name = "uk_refresh_tokens_token_hash", columnNames = "token_hash"),
        indexes = {
                @Index(name = "idx_refresh_tokens_user_id", columnList = "user_id"),
                @Index(name = "idx_refresh_tokens_family_id", columnList = "family_id")
        })
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, foreignKey = @ForeignKey(name = "fk_refresh_tokens_user"))
    private User user;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "family_id", nullable = false, length = 36)
    private String familyId;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** JPA 전용 기본 생성자. */
    protected RefreshToken() {
    }

    /** 새 refresh 토큰 행. revokedAt은 null(살아 있음)로 시작한다. */
    public RefreshToken(User user, String tokenHash, String familyId, Instant expiresAt, Instant createdAt) {
        this.user = user;
        this.tokenHash = tokenHash;
        this.familyId = familyId;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
    }

    /** PK. */
    public Long getId() {
        return id;
    }

    /** 토큰 주인(지연 로딩). */
    public User getUser() {
        return user;
    }

    /** 토큰 원문의 SHA-256 해시(hex 64자). */
    public String getTokenHash() {
        return tokenHash;
    }

    /** 같은 로그인에서 rotation으로 이어진 토큰 묶음의 ID. */
    public String getFamilyId() {
        return familyId;
    }

    /** 만료 시각. */
    public Instant getExpiresAt() {
        return expiresAt;
    }

    /** 폐기 시각. null이면 아직 살아 있다. */
    public Instant getRevokedAt() {
        return revokedAt;
    }

    /** 발급 시각. */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /** 폐기됐는지 여부. */
    public boolean isRevoked() {
        // 1) 폐기 판정: revokedAt이 찍혀 있으면 폐기된 토큰이다(만료 여부는 따로 본다)
        return revokedAt != null;
    }
}
