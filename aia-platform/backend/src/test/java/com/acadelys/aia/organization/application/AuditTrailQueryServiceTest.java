package com.acadelys.aia.organization.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.security.OrgContext;
import com.acadelys.aia.common.security.port.UserDirectory;
import com.acadelys.aia.organization.application.AuditTrailQueryService.AuditEntryView;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

class AuditTrailQueryServiceTest {

    private static final Long ORG_ID = 7L;

    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final CurrentContext currentContext = mock(CurrentContext.class);
    private final AuditTrailQueryService service =
            new AuditTrailQueryService(repository, userDirectory, currentContext);

    @Test
    void returnsTenantScopedEntriesWithActorNamesAndNoInternalIds() {
        when(currentContext.requireOrganization()).thenReturn(orgContext());
        AuditLog login = entry(1L, ORG_ID, 42L, "USER", "LOGIN_SUCCESS", "user", "01USER", "corr-1");
        AuditLog system = entry(2L, ORG_ID, null, "SYSTEM", "INVITATION_EXPIRED", "invitation", "01INV", null);
        when(repository.findByOrgIdOrderByIdDesc(eq(ORG_ID), any(Pageable.class)))
                .thenReturn(List.of(login, system));
        when(userDirectory.usersByIds(anyCollection()))
                .thenReturn(Map.of(42L, new UserDirectory.UserView(42L, "01U42", "a@b.c", "Amine Test", "ACTIVE")));

        List<AuditEntryView> entries = service.recentEntries(50);

        assertThat(entries).hasSize(2);
        assertThat(entries.get(0)).isEqualTo(new AuditEntryView("LOGIN_SUCCESS", "USER", "Amine Test",
                "user", "01USER", "2026-10-01T10:00", "corr-1"));
        assertThat(entries.get(1).actorName()).isNull();
        assertThat(entries.get(1).action()).isEqualTo("INVITATION_EXPIRED");
    }

    @Test
    void clampsTheRequestedLimitToTheAllowedRange() {
        when(currentContext.requireOrganization()).thenReturn(orgContext());
        when(repository.findByOrgIdOrderByIdDesc(eq(ORG_ID), any(Pageable.class))).thenReturn(List.of());

        service.recentEntries(10_000);
        verify(repository).findByOrgIdOrderByIdDesc(eq(ORG_ID),
                eq(org.springframework.data.domain.PageRequest.of(0, AuditTrailQueryService.MAX_LIMIT)));

        service.recentEntries(-5);
        verify(repository).findByOrgIdOrderByIdDesc(eq(ORG_ID),
                eq(org.springframework.data.domain.PageRequest.of(0, 1)));
    }

    @Test
    void skipsTheDirectoryLookupWhenNoActorIsKnown() {
        AuditLog scheduled = entry(3L, ORG_ID, null, "SYSTEM", "SCHEDULER_RUN", null, null, null);
        when(currentContext.requireOrganization()).thenReturn(orgContext());
        when(repository.findByOrgIdOrderByIdDesc(eq(ORG_ID), any(Pageable.class)))
                .thenReturn(List.of(scheduled));

        List<AuditEntryView> entries = service.recentEntries(5);

        assertThat(entries).hasSize(1);
        verify(userDirectory, never()).usersByIds(anyCollection());
    }

    private static OrgContext orgContext() {
        return new OrgContext(ORG_ID, "01ORG", "Demo workspace", "ADMIN", Set.of());
    }

    private static AuditLog entry(Long id, Long orgId, Long actorUserId, String actorType, String action,
            String entityType, String entityId, String correlationId) {
        AuditLog log = mock(AuditLog.class);
        when(log.getId()).thenReturn(id);
        when(log.getOrgId()).thenReturn(orgId);
        when(log.getActorUserId()).thenReturn(actorUserId);
        when(log.getActorType()).thenReturn(actorType);
        when(log.getAction()).thenReturn(action);
        when(log.getEntityType()).thenReturn(entityType);
        when(log.getEntityId()).thenReturn(entityId);
        when(log.getCorrelationId()).thenReturn(correlationId);
        when(log.getCreatedAt()).thenReturn(LocalDateTime.parse("2026-10-01T10:00"));
        return log;
    }
}
