package com.acadelys.aia.organization.infrastructure;

import com.acadelys.aia.organization.domain.OrganizationMember;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence for {@link OrganizationMember}. All queries are scoped by
 * organization or by user — there is no unscoped listing, by design.
 */
public interface OrganizationMemberRepository extends JpaRepository<OrganizationMember, Long> {

    @Query("""
            SELECT m FROM OrganizationMember m
            JOIN FETCH m.organization o
            JOIN FETCH m.role
            WHERE m.userId = :userId AND m.status = 'ACTIVE' AND o.status = 'ACTIVE'
            ORDER BY o.name
            """)
    List<OrganizationMember> findActiveByUserId(@Param("userId") Long userId);

    @Query("""
            SELECT m FROM OrganizationMember m
            JOIN FETCH m.organization o
            JOIN FETCH m.role
            WHERE m.userId = :userId AND o.publicId = :orgPublicId
              AND m.status = 'ACTIVE' AND o.status = 'ACTIVE'
            """)
    Optional<OrganizationMember> findActiveMembership(@Param("userId") Long userId,
            @Param("orgPublicId") String orgPublicId);

    @Query("""
            SELECT m FROM OrganizationMember m
            JOIN FETCH m.organization o
            JOIN FETCH m.role
            WHERE m.userId = :userId AND m.organization.id = :orgId
              AND m.status = 'ACTIVE' AND o.status = 'ACTIVE'
            """)
    Optional<OrganizationMember> findActiveMembershipByOrgId(@Param("userId") Long userId,
            @Param("orgId") Long orgId);

    @Query("""
            SELECT m FROM OrganizationMember m
            JOIN FETCH m.role
            WHERE m.organization.id = :orgId
            ORDER BY m.createdAt
            """)
    List<OrganizationMember> findAllByOrgId(@Param("orgId") Long orgId);
}
