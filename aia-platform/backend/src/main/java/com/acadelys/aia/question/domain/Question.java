package com.acadelys.aia.question.domain;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import org.springframework.http.HttpStatus;

/**
 * Logical head of an assessment item (architecture doc §11.7). The head
 * carries identity and cross-version metadata (type, anti-cheat level,
 * tags); all content lives in {@link QuestionVersion} rows so editing never
 * destroys history.
 *
 * <p>Lifecycle is derived, never stored redundantly: DRAFT (never
 * published), ACTIVE (has a current published version), ARCHIVED
 * (archived_at set — read-only, cannot be newly attached to pipelines,
 * history stays readable).</p>
 */
@Entity
@Table(name = "questions")
public class Question {

    /** Derived lifecycle used by the API and list filters. */
    public enum Lifecycle {
        DRAFT,
        ACTIVE,
        ARCHIVED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    /** The type is fixed at creation — a QCM never mutates into CODE. */
    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, updatable = false, length = 20)
    private QuestionType type;

    @Enumerated(EnumType.STRING)
    @Column(name = "anti_cheat_level", nullable = false, length = 10)
    private AntiCheatLevel antiCheatLevel;

    /** Head pointer to the single current published version (§11.7). */
    @Column(name = "current_version_id")
    private Long currentVersionId;

    /** Serializes concurrent publishes — the loser gets a clean 409. */
    @jakarta.persistence.Version
    @Column(name = "optimistic_lock", nullable = false)
    private int optimisticLock;

    @Column(name = "created_by", nullable = false, updatable = false)
    private Long createdBy;

    /**
     * Self-referential link to the question this one was generated from
     * (B5 AI variants). Exactly one parent per variant; a variant remains
     * a fully independent head afterwards — archiving, republishing and
     * pipelines never follow the link.
     */
    @Column(name = "variant_of_id", updatable = false)
    private Long variantOfId;

    @Column(name = "archived_at")
    private LocalDateTime archivedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected Question() {
    }

    private Question(String publicId, Long orgId, QuestionType type, AntiCheatLevel antiCheatLevel,
            Long createdBy, LocalDateTime now) {
        this.publicId = publicId;
        this.orgId = orgId;
        this.type = type;
        this.antiCheatLevel = antiCheatLevel == null ? AntiCheatLevel.MEDIUM : antiCheatLevel;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    public static Question create(String publicId, Long orgId, QuestionType type,
            AntiCheatLevel antiCheatLevel, Long createdBy, LocalDateTime now) {
        return new Question(publicId, orgId, type, antiCheatLevel, createdBy, now);
    }

    /** AI-generated variant head: same type, independent lifecycle, linked once. */
    public static Question createVariant(String publicId, Long orgId, QuestionType type,
            AntiCheatLevel antiCheatLevel, Long createdBy, Long parentInternalId,
            LocalDateTime now) {
        Question variant = new Question(publicId, orgId, type, antiCheatLevel, createdBy, now);
        variant.variantOfId = parentInternalId;
        return variant;
    }

    public Lifecycle lifecycle() {
        if (archivedAt != null) {
            return Lifecycle.ARCHIVED;
        }
        return currentVersionId == null ? Lifecycle.DRAFT : Lifecycle.ACTIVE;
    }

    public void updateMetadata(AntiCheatLevel newLevel, LocalDateTime now) {
        requireNotArchived();
        this.antiCheatLevel = newLevel;
        this.updatedAt = now;
    }

    /** Moves the head pointer after a successful publish (transactional). */
    public void pointCurrentVersionTo(Long versionId, LocalDateTime now) {
        requireNotArchived();
        this.currentVersionId = versionId;
        this.updatedAt = now;
    }

    public void archive(LocalDateTime now) {
        requireNotArchived();
        this.archivedAt = now;
        this.updatedAt = now;
    }

    public void restore(LocalDateTime now) {
        if (archivedAt == null) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "The question is not archived.");
        }
        this.archivedAt = null;
        this.updatedAt = now;
    }

    /** Guard shared by every mutating operation. */
    public void requireNotArchived() {
        if (archivedAt != null) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.QUESTION_ARCHIVED,
                    "The question is archived and read-only. Restore it first.");
        }
    }

    public void touch(LocalDateTime now) {
        this.updatedAt = now;
    }

    public boolean isArchived() {
        return archivedAt != null;
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public Long getOrgId() {
        return orgId;
    }

    public QuestionType getType() {
        return type;
    }

    public AntiCheatLevel getAntiCheatLevel() {
        return antiCheatLevel;
    }

    public Long getCurrentVersionId() {
        return currentVersionId;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    /** Public id of the variant's parent question, or null (plain questions). */
    public Long getVariantOfId() {
        return variantOfId;
    }

    public LocalDateTime getArchivedAt() {
        return archivedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
