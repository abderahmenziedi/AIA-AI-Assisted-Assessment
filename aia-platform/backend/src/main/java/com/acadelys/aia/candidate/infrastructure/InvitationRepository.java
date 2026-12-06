package com.acadelys.aia.candidate.infrastructure;

import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.candidate.domain.InvitationStatus;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Invitation persistence. The candidate-facing lookup is by token hash only
 * (never by raw token, never by id); recruiter lookups are org-scoped.
 */
public interface InvitationRepository extends JpaRepository<Invitation, Long> {

    Optional<Invitation> findByTokenHash(String tokenHash);

    Optional<Invitation> findByPublicIdAndOrgId(String publicId, Long orgId);

    List<Invitation> findByApplicationIdOrderByIdDesc(Long applicationId);

    Optional<Invitation> findFirstByApplicationIdOrderByIdDesc(Long applicationId);

    /** Current (latest) invitation of each application in one round-trip. */
    @Query("""
            SELECT i FROM Invitation i
            WHERE i.applicationId IN :applicationIds
              AND i.id = (SELECT MAX(i2.id) FROM Invitation i2
                          WHERE i2.applicationId = i.applicationId)
            """)
    List<Invitation> findLatestByApplicationIds(
            @Param("applicationIds") Collection<Long> applicationIds);

    /**
     * Atomic single-use consumption (§12): flips the invitation to CONSUMED
     * only if it is still active and unexpired. Returns 0 when a concurrent
     * accept, a revocation or the expiry clock won the race — the caller
     * must treat that as "already used / no longer active".
     */
    @Modifying
    @Query("""
            UPDATE Invitation i
            SET i.status = com.acadelys.aia.candidate.domain.InvitationStatus.CONSUMED,
                i.consumedAt = :now, i.updatedAt = :now
            WHERE i.id = :id
              AND i.status IN :activeStatuses
              AND i.expiresAt > :now
            """)
    int consume(@Param("id") Long id,
            @Param("activeStatuses") Collection<InvitationStatus> activeStatuses,
            @Param("now") LocalDateTime now);

    /** Live (active, unexpired) invitations of one organization. */
    long countByOrgIdAndStatusInAndExpiresAtAfter(Long orgId,
            Collection<InvitationStatus> statuses, LocalDateTime now);

    /**
     * Invitations whose first relance is due: delivered (or at least
     * created) but never opened, deadline still ahead, reminder budget not
     * exhausted, and no reminder sent yet while the first-delivery marker
     * (sent_at, else created_at) is older than {@code cutoff}.
     */
    @Query("""
            SELECT i FROM Invitation i
            WHERE i.status IN :statuses
              AND i.expiresAt > :now
              AND i.reminderCount < :max
              AND i.lastReminderAt IS NULL
              AND COALESCE(i.sentAt, i.createdAt) <= :cutoff
            ORDER BY i.id ASC
            """)
    List<Invitation> findPendingFirstReminders(
            @Param("statuses") Collection<InvitationStatus> statuses,
            @Param("now") LocalDateTime now,
            @Param("max") int max,
            @Param("cutoff") LocalDateTime cutoff);

    /**
     * Invitations whose next relance is due: never opened, unexpired,
     * reminder budget not exhausted, and the previous reminder is older
     * than {@code cutoff}.
     */
    @Query("""
            SELECT i FROM Invitation i
            WHERE i.status IN :statuses
              AND i.expiresAt > :now
              AND i.reminderCount < :max
              AND i.lastReminderAt IS NOT NULL
              AND i.lastReminderAt <= :cutoff
            ORDER BY i.id ASC
            """)
    List<Invitation> findPendingRepeatReminders(
            @Param("statuses") Collection<InvitationStatus> statuses,
            @Param("now") LocalDateTime now,
            @Param("max") int max,
            @Param("cutoff") LocalDateTime cutoff);
}
