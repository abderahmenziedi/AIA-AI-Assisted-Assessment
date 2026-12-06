package com.acadelys.aia.organization.domain;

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
 * Tenant root (architecture doc §7): all business data created in later
 * phases hangs off an organization via {@code org_id}.
 */
@Entity
@Table(name = "organizations")
public class Organization {

    /** Organization lifecycle states. */
    public enum Status {
        ACTIVE,
        SUSPENDED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "slug", nullable = false, length = 100)
    private String slug;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected Organization() {
    }

    private Organization(String publicId, String name, String slug, LocalDateTime createdAt) {
        this.publicId = publicId;
        this.name = name;
        this.slug = slug;
        this.status = Status.ACTIVE;
        this.createdAt = createdAt;
    }

    public static Organization create(String publicId, String name, String slug, LocalDateTime now) {
        return new Organization(publicId, name, slug, now);
    }

    public boolean isActive() {
        return status == Status.ACTIVE;
    }

    /** Renames the organization; the slug is immutable and never derived again. */
    public void rename(String name, LocalDateTime now) {
        this.name = name;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public String getName() {
        return name;
    }

    public String getSlug() {
        return slug;
    }

    public Status getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
