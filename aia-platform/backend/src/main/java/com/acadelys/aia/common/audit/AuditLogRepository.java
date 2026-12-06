package com.acadelys.aia.common.audit;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence for {@link AuditLog}. Insert-only from the application's point
 * of view; the read methods serve the AUDIT_READ trail and the tests.
 */
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    /** Most recent entries of one organization, newest first (AUDIT_READ trail). */
    List<AuditLog> findByOrgIdOrderByIdDesc(Long orgId, Pageable pageable);

    List<AuditLog> findByActionOrderByIdDesc(String action);

    List<AuditLog> findByActorUserIdOrderByIdDesc(Long actorUserId);

    /** Trail of one entity (P10 timeline: application status changes). */
    List<AuditLog> findByOrgIdAndEntityTypeAndEntityIdOrderByIdAsc(Long orgId, String entityType,
            String entityId);
}
