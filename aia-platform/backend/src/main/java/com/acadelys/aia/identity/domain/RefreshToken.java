package com.acadelys.aia.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * One rotation step of a refresh-token session.
 *
 * <p>The raw token never touches the database — only its SHA-256 hash is
 * stored, so a database leak does not yield usable sessions. All rotations
 * of one login session share a {@code familyId}; reuse of a non-ACTIVE
 * token revokes the entire family (theft detection, architecture doc §8).</p>
 */
@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "family_id", nullable = false, updatable = false, length = 26)
    private String familyId;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private RefreshTokenStatus status;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "rotated_at")
    private LocalDateTime rotatedAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected RefreshToken() {
    }

    private RefreshToken(Long userId, String familyId, String tokenHash,
            LocalDateTime expiresAt, LocalDateTime createdAt) {
        this.userId = userId;
        this.familyId = familyId;
        this.tokenHash = tokenHash;
        this.status = RefreshTokenStatus.ACTIVE;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
    }

    public static RefreshToken issue(Long userId, String familyId, String tokenHash,
            LocalDateTime expiresAt, LocalDateTime now) {
        return new RefreshToken(userId, familyId, tokenHash, expiresAt, now);
    }

    public void markRotated(LocalDateTime now) {
        this.status = RefreshTokenStatus.ROTATED;
        this.rotatedAt = now;
    }

    public void markRevoked(LocalDateTime now) {
        this.status = RefreshTokenStatus.REVOKED;
        this.revokedAt = now;
    }

    public boolean isExpired(LocalDateTime now) {
        return expiresAt.isBefore(now);
    }

    public boolean isActive() {
        return status == RefreshTokenStatus.ACTIVE;
    }

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public String getFamilyId() {
        return familyId;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public RefreshTokenStatus getStatus() {
        return status;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
