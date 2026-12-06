package com.acadelys.aia.candidate.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.Locale;

/**
 * Candidate — global identity of one person (architecture doc §11.5).
 *
 * <p>Deliberately NOT org-owned: uniqueness is the normalized email, and an
 * organization only ever sees a candidate through its own
 * {@link Application} rows. Candidates are not recruiter {@code User}s —
 * they authenticate through invitation tokens, never passwords; the
 * {@code userId} column is reserved for the future optional candidate
 * account linkage ("suit sa progression") and stays null in this phase.</p>
 */
@Entity
@Table(name = "candidates")
public class Candidate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    /** Always stored normalized — see {@link #normalizeEmail(String)}. */
    @Column(name = "email", nullable = false, length = 320)
    private String email;

    @Column(name = "full_name", nullable = false, length = 160)
    private String fullName;

    @Column(name = "phone", length = 40)
    private String phone;

    /** Future candidate-account linkage; unused in P6. */
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /** Reserved for the future GDPR erasure flow; unused in P6. */
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    protected Candidate() {
    }

    /** Creates a candidate; the email must already be normalized. */
    public static Candidate create(String publicId, String normalizedEmail, String fullName,
            String phone, LocalDateTime now) {
        Candidate candidate = new Candidate();
        candidate.publicId = publicId;
        candidate.email = normalizedEmail;
        candidate.fullName = fullName;
        candidate.phone = phone;
        candidate.createdAt = now;
        return candidate;
    }

    /**
     * Canonical email form used for uniqueness and lookups: trimmed and
     * lowercased, so {@code John.Doe@Example.com} and
     * {@code john.doe@example.com} resolve to the same identity.
     */
    public static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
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

    public String getFullName() {
        return fullName;
    }

    public String getPhone() {
        return phone;
    }

    public Long getUserId() {
        return userId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }
}
