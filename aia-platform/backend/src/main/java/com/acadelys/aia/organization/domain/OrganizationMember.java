package com.acadelys.aia.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Tenant-owned membership linking a user to an organization with a role.
 * The user is referenced by internal id only (no JPA relation) to keep the
 * identity and organization modules decoupled; user details are fetched
 * through the {@code UserDirectory} port when needed.
 */
@Entity
@Table(name = "organization_members")
public class OrganizationMember {

    /** Membership lifecycle states. */
    public enum Status {
        ACTIVE,
        SUSPENDED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "org_id", nullable = false)
    private Organization organization;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "role_id", nullable = false)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected OrganizationMember() {
    }

    private OrganizationMember(Organization organization, Long userId, Role role, LocalDateTime createdAt) {
        this.organization = organization;
        this.userId = userId;
        this.role = role;
        this.status = Status.ACTIVE;
        this.createdAt = createdAt;
    }

    public static OrganizationMember join(Organization organization, Long userId, Role role, LocalDateTime now) {
        return new OrganizationMember(organization, userId, role, now);
    }

    public boolean isActive() {
        return status == Status.ACTIVE;
    }

    public Long getId() {
        return id;
    }

    public Organization getOrganization() {
        return organization;
    }

    public Long getUserId() {
        return userId;
    }

    public Role getRole() {
        return role;
    }

    public Status getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
