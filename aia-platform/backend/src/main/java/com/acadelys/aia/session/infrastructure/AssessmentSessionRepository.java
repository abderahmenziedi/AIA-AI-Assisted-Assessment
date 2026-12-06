package com.acadelys.aia.session.infrastructure;

import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.domain.SessionStatus;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Sessions — resolved through the owning application, never by raw id.
 *
 * <p>All state transitions are CONDITIONAL single updates (§55 of the
 * phase brief): concurrent starts/completions race on the status guard,
 * exactly one caller wins, the losers reload and return the fresh state.
 * {@code clearAutomatically} keeps the persistence context honest after
 * each bulk update.</p>
 */
public interface AssessmentSessionRepository extends JpaRepository<AssessmentSession, Long> {

    Optional<AssessmentSession> findByApplicationId(Long applicationId);

    Optional<AssessmentSession> findByApplicationIdAndOrgId(Long applicationId, Long orgId);

    /** READY → IN_PROGRESS; establishes the authoritative deadline. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AssessmentSession s
            SET s.status = com.acadelys.aia.session.domain.SessionStatus.IN_PROGRESS,
                s.startedAt = :now, s.expiresAt = :deadline,
                s.lastActivityAt = :now, s.updatedAt = :now
            WHERE s.id = :id AND s.status = com.acadelys.aia.session.domain.SessionStatus.READY
            """)
    int start(@Param("id") Long id, @Param("now") LocalDateTime now,
            @Param("deadline") LocalDateTime deadline);

    /** IN_PROGRESS → COMPLETED (last step finished). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AssessmentSession s
            SET s.status = com.acadelys.aia.session.domain.SessionStatus.COMPLETED,
                s.completedAt = :now, s.lastActivityAt = :now, s.updatedAt = :now
            WHERE s.id = :id AND s.status = com.acadelys.aia.session.domain.SessionStatus.IN_PROGRESS
            """)
    int complete(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** Lazy expiry: any live status → EXPIRED once the deadline passed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AssessmentSession s
            SET s.status = com.acadelys.aia.session.domain.SessionStatus.EXPIRED, s.updatedAt = :now
            WHERE s.id = :id AND s.status IN :liveStatuses
            """)
    int expire(@Param("id") Long id, @Param("liveStatuses") Iterable<SessionStatus> liveStatuses,
            @Param("now") LocalDateTime now);

    /** Lightweight activity ping (autosave, state reads while running). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE AssessmentSession s SET s.lastActivityAt = :now WHERE s.id = :id")
    int touch(@Param("id") Long id, @Param("now") LocalDateTime now);
}
