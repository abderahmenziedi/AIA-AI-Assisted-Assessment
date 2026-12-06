package com.acadelys.aia.session.infrastructure;

import com.acadelys.aia.session.domain.SessionStep;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Snapshot steps of one session, always read in runtime order. State
 * transitions are conditional updates — see
 * {@link AssessmentSessionRepository} for the race-resolution rationale.
 */
public interface SessionStepRepository extends JpaRepository<SessionStep, Long> {

    List<SessionStep> findBySessionIdOrderByStepOrderAsc(Long sessionId);

    Optional<SessionStep> findBySessionIdAndStepOrder(Long sessionId, int stepOrder);

    /** LOCKED → AVAILABLE (session start / previous step finished). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE SessionStep s
            SET s.status = com.acadelys.aia.session.domain.SessionStepStatus.AVAILABLE,
                s.updatedAt = :now
            WHERE s.id = :id AND s.status = com.acadelys.aia.session.domain.SessionStepStatus.LOCKED
            """)
    int unlock(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** AVAILABLE → IN_PROGRESS; the step timer starts server-side. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE SessionStep s
            SET s.status = com.acadelys.aia.session.domain.SessionStepStatus.IN_PROGRESS,
                s.startedAt = :now, s.expiresAt = :deadline, s.updatedAt = :now
            WHERE s.id = :id AND s.status = com.acadelys.aia.session.domain.SessionStepStatus.AVAILABLE
            """)
    int start(@Param("id") Long id, @Param("now") LocalDateTime now,
            @Param("deadline") LocalDateTime deadline);

    /** IN_PROGRESS → COMPLETED (candidate submission). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE SessionStep s
            SET s.status = com.acadelys.aia.session.domain.SessionStepStatus.COMPLETED,
                s.completedAt = :now, s.updatedAt = :now
            WHERE s.id = :id
              AND s.status = com.acadelys.aia.session.domain.SessionStepStatus.IN_PROGRESS
            """)
    int complete(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** IN_PROGRESS → EXPIRED (deadline passed; saved answers stand). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE SessionStep s
            SET s.status = com.acadelys.aia.session.domain.SessionStepStatus.EXPIRED,
                s.completedAt = :now, s.updatedAt = :now
            WHERE s.id = :id
              AND s.status = com.acadelys.aia.session.domain.SessionStepStatus.IN_PROGRESS
            """)
    int expire(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** Terminal sweep when the whole session expires. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE SessionStep s
            SET s.status = com.acadelys.aia.session.domain.SessionStepStatus.EXPIRED,
                s.updatedAt = :now
            WHERE s.sessionId = :sessionId
              AND s.status IN (com.acadelys.aia.session.domain.SessionStepStatus.AVAILABLE,
                               com.acadelys.aia.session.domain.SessionStepStatus.IN_PROGRESS,
                               com.acadelys.aia.session.domain.SessionStepStatus.LOCKED)
            """)
    int expireAllLive(@Param("sessionId") Long sessionId, @Param("now") LocalDateTime now);
}
