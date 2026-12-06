package com.acadelys.aia.organization.application;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.security.port.UserDirectory;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only audit trail of the active organization (AUDIT_READ). The
 * organization id comes from the validated {@link CurrentContext}, never from
 * client input, so the trail cannot leak across tenants. Entries expose the
 * action, the actor's display name and the entity reference only: the stored
 * metadata and the internal row identifiers are never returned.
 */
@Service
public class AuditTrailQueryService {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;

    private final AuditLogRepository auditLogRepository;
    private final UserDirectory userDirectory;
    private final CurrentContext currentContext;

    public AuditTrailQueryService(AuditLogRepository auditLogRepository,
            UserDirectory userDirectory, CurrentContext currentContext) {
        this.auditLogRepository = auditLogRepository;
        this.userDirectory = userDirectory;
        this.currentContext = currentContext;
    }

    /**
     * The newest audit entries of the active organization.
     *
     * @param requestedLimit requested page size; clamped to 1..{@value #MAX_LIMIT}
     * @return entries, newest first
     */
    @Transactional(readOnly = true)
    public List<AuditEntryView> recentEntries(int requestedLimit) {
        Long orgId = currentContext.requireOrganization().orgId();
        int limit = Math.max(1, Math.min(requestedLimit, MAX_LIMIT));
        List<AuditLog> rows = auditLogRepository.findByOrgIdOrderByIdDesc(orgId, PageRequest.of(0, limit));
        Set<Long> actorIds = rows.stream()
                .map(AuditLog::getActorUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, UserDirectory.UserView> users = actorIds.isEmpty()
                ? Map.of()
                : userDirectory.usersByIds(actorIds);
        return rows.stream()
                .map(row -> new AuditEntryView(
                        row.getAction(),
                        row.getActorType(),
                        actorName(row, users),
                        row.getEntityType(),
                        row.getEntityId(),
                        row.getCreatedAt().toString(),
                        row.getCorrelationId()))
                .toList();
    }

    private static String actorName(AuditLog row, Map<Long, UserDirectory.UserView> users) {
        if (row.getActorUserId() == null) {
            return null;
        }
        UserDirectory.UserView user = users.get(row.getActorUserId());
        return user == null ? null : user.fullName();
    }

    /**
     * Safe audit projection.
     *
     * @param action        audit action code, e.g. LOGIN_SUCCESS
     * @param actorType     USER or SYSTEM
     * @param actorName     actor display name, null for system actions
     * @param entityType    kind of entity the action touched, may be null
     * @param entityId      public identifier of that entity, may be null
     * @param createdAt     ISO timestamp (UTC)
     * @param correlationId request correlation id, may be null
     */
    public record AuditEntryView(String action, String actorType, String actorName,
            String entityType, String entityId, String createdAt, String correlationId) {
    }
}
