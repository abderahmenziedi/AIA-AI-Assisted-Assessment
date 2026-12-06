package com.acadelys.aia.question.domain;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.Locale;
import org.springframework.http.HttpStatus;

/**
 * Org-owned assessable competency (architecture doc §7, §11.2). Skills are
 * data-driven — nothing in the codebase hardcodes skill names. Identity is
 * the normalized slug, so "Java" and "java" are the same skill. Archive
 * semantics only: future evidence and skill scores must keep resolving.
 */
@Entity
@Table(name = "skills")
public class Skill {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "slug", nullable = false, length = 120)
    private String slug;

    @Column(name = "category", length = 120)
    private String category;

    @Column(name = "description")
    private String description;

    @Column(name = "archived_at")
    private LocalDateTime archivedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected Skill() {
    }

    private Skill(String publicId, Long orgId, String name, String slug, String category,
            String description, LocalDateTime now) {
        this.publicId = publicId;
        this.orgId = orgId;
        this.name = name;
        this.slug = slug;
        this.category = category;
        this.description = description;
        this.createdAt = now;
    }

    public static Skill create(String publicId, Long orgId, String name, String category,
            String description, LocalDateTime now) {
        // The slug is derived (and validated) before construction so the
        // constructor itself never throws.
        return new Skill(publicId, orgId, name, slugOf(name), category, description, now);
    }

    /** Normalized identity: lowercase, spaces/symbols collapsed to dashes. */
    public static String slugOf(String name) {
        String slug = name.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9+#.]+", "-")
                .replaceAll("(^-+)|(-+$)", "");
        if (slug.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    "The skill name must contain at least one letter or digit.");
        }
        return slug;
    }

    public void update(String newName, String newCategory, String newDescription, LocalDateTime now) {
        requireNotArchived();
        this.name = newName;
        this.slug = slugOf(newName);
        this.category = newCategory;
        this.description = newDescription;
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
                    "The skill is not archived.");
        }
        this.archivedAt = null;
        this.updatedAt = now;
    }

    public void requireNotArchived() {
        if (archivedAt != null) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "The skill is archived. Restore it first.");
        }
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

    public String getName() {
        return name;
    }

    public String getSlug() {
        return slug;
    }

    public String getCategory() {
        return category;
    }

    public String getDescription() {
        return description;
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
