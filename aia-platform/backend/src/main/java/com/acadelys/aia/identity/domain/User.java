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
 * Platform account (identity root — not tenant-owned; tenancy is expressed
 * through organization memberships).
 *
 * <p>Security invariants: {@code email} is stored normalized (trimmed,
 * lower-case); {@code passwordHash} only ever contains an Argon2id encoded
 * hash and is never serialized into API DTOs; {@code tokenVersion} is a
 * server-side revocation lever — bumping it invalidates every outstanding
 * access token for the user.</p>
 */
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "email", nullable = false, length = 320)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "auth_provider", nullable = false, length = 20)
    private AuthProvider authProvider;

    @Column(name = "auth_provider_subject", length = 100)
    private String authProviderSubject;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private UserStatus status;

    @Column(name = "is_platform_admin", nullable = false)
    private boolean platformAdmin;

    @Column(name = "token_version", nullable = false)
    private int tokenVersion;

    @Column(name = "last_login_at")
    private LocalDateTime lastLoginAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    protected User() {
    }

    private User(String publicId, String email, String passwordHash, String fullName, LocalDateTime createdAt) {
        this.publicId = publicId;
        this.email = email;
        this.passwordHash = passwordHash;
        this.authProvider = AuthProvider.PASSWORD;
        this.authProviderSubject = null;
        this.fullName = fullName;
        this.status = UserStatus.ACTIVE;
        this.platformAdmin = false;
        this.tokenVersion = 0;
        this.createdAt = createdAt;
    }

    /** Creates an ACTIVE user; {@code email} must already be normalized. */
    public static User register(String publicId, String normalizedEmail, String passwordHash,
            String fullName, LocalDateTime now) {
        return new User(publicId, normalizedEmail, passwordHash, fullName, now);
    }

    /**
     * Creates an ACTIVE account from a verified OAuth2 identity (B4).
     *
     * <p>{@code noPasswordHash} is an Argon2id hash of an unguessable random
     * value: the account has no usable password (keeps {@code password_hash}
     * NOT NULL and the hash-only invariant), while the timing-equalized
     * password login path still behaves identically. The user will be linked
     * again by verified email on later SSO sign-ins.</p>
     */
    public static User registeredViaSso(String publicId, String normalizedEmail, String fullName,
            AuthProvider authProvider, String authProviderSubject, String noPasswordHash, LocalDateTime now) {
        User user = new User(publicId, normalizedEmail, noPasswordHash, fullName, now);
        user.authProvider = authProvider;
        user.authProviderSubject = authProviderSubject;
        return user;
    }

    /** Binds a password account to an SSO identity (link by verified email). */
    public void bindSsoIdentity(AuthProvider authProvider, String authProviderSubject, LocalDateTime now) {
        this.authProvider = authProvider;
        this.authProviderSubject = authProviderSubject;
        this.updatedAt = now;
    }

    public void recordLogin(LocalDateTime now) {
        this.lastLoginAt = now;
        this.updatedAt = now;
    }

    public void suspend(LocalDateTime now) {
        this.status = UserStatus.SUSPENDED;
        this.tokenVersion++;
        this.updatedAt = now;
    }

    public void disable(LocalDateTime now) {
        this.status = UserStatus.DISABLED;
        this.tokenVersion++;
        this.updatedAt = now;
    }

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public AuthProvider getAuthProvider() {
        return authProvider;
    }

    public String getAuthProviderSubject() {
        return authProviderSubject;
    }

    /** True for accounts with no usable password (created/linked via SSO). */
    public boolean isSsoAccount() {
        return authProvider != null && authProvider != AuthProvider.PASSWORD;
    }

    public String getFullName() {
        return fullName;
    }

    public UserStatus getStatus() {
        return status;
    }

    public boolean isPlatformAdmin() {
        return platformAdmin;
    }

    public int getTokenVersion() {
        return tokenVersion;
    }

    public LocalDateTime getLastLoginAt() {
        return lastLoginAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
