package com.acadelys.aia.organization.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.Set;

/**
 * RBAC role: a named set of permissions. System roles (OWNER, ADMIN,
 * RECRUITER, INTERVIEWER) are seeded by migration with {@code orgId = null};
 * per-organization custom roles are a future extension the schema already
 * supports. The permission strings mirror the code-defined
 * {@link com.acadelys.aia.common.security.Permission} catalog.
 */
@Entity
@Table(name = "roles")
public class Role {

    /** System role names seeded in V2. */
    public static final String OWNER = "OWNER";
    /** System role: full organization administration. */
    public static final String ADMIN = "ADMIN";
    /** System role: hiring content and candidate management. */
    public static final String RECRUITER = "RECRUITER";
    /** System role: interview execution and evaluation. */
    public static final String INTERVIEWER = "INTERVIEWER";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "org_id")
    private Long orgId;

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    @Column(name = "is_system", nullable = false)
    private boolean system;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "role_permissions", joinColumns = @JoinColumn(name = "role_id"))
    @Column(name = "permission", nullable = false, length = 64)
    private Set<String> permissions;

    protected Role() {
    }

    public Long getId() {
        return id;
    }

    public Long getOrgId() {
        return orgId;
    }

    public String getName() {
        return name;
    }

    public boolean isSystem() {
        return system;
    }

    public Set<String> getPermissions() {
        return Set.copyOf(permissions);
    }
}
