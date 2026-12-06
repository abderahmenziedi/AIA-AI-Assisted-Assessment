package com.acadelys.aia.execution.infrastructure;

import com.acadelys.aia.execution.domain.CodeRun;
import com.acadelys.aia.execution.domain.CodeRunStatus;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Code-run evidence records. Status transitions after enqueue are conditional
 * bulk updates so a redelivered result message can never overwrite a run that
 * has already reached a terminal state (idempotency by run id, §14.3).
 */
public interface CodeRunRepository extends JpaRepository<CodeRun, Long> {

    Optional<CodeRun> findByPublicId(String publicId);

    Optional<CodeRun> findByPublicIdAndOrgId(String publicId, Long orgId);

    List<CodeRun> findBySessionStepIdAndQuestionIdOrderByIdDesc(Long sessionStepId, Long questionId,
            Pageable pageable);

    long countBySessionStepIdAndQuestionId(Long sessionStepId, Long questionId);

    /** All runs of one session, oldest first — bulk evidence load for scoring. */
    List<CodeRun> findBySessionIdOrderByIdAsc(Long sessionId);

    long countByStatusIn(List<CodeRunStatus> statuses);

    /** QUEUED → RUNNING when the runner picks the job up. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE CodeRun r
            SET r.status = com.acadelys.aia.execution.domain.CodeRunStatus.RUNNING,
                r.startedAt = :now, r.updatedAt = :now
            WHERE r.publicId = :publicId
              AND r.status = com.acadelys.aia.execution.domain.CodeRunStatus.QUEUED
            """)
    int markRunning(@Param("publicId") String publicId, @Param("now") LocalDateTime now);

    /**
     * Any non-terminal state → a terminal result. The guard on the current
     * status makes result ingestion idempotent: a duplicate or late message
     * updates zero rows and is acked without harm. Transactional at the
     * repository so callers outside a transaction (e.g. the publish-failure
     * path of run creation) work too.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE CodeRun r
            SET r.status = :status,
                r.exitClass = :exitClass,
                r.compileResultJson = :compileResultJson,
                r.testResultJson = :testResultJson,
                r.logObjectKey = :logObjectKey,
                r.durationMs = :durationMs,
                r.memoryKb = :memoryKb,
                r.message = :message,
                r.completedAt = :now,
                r.updatedAt = :now
            WHERE r.publicId = :publicId
              AND r.status IN (com.acadelys.aia.execution.domain.CodeRunStatus.QUEUED,
                               com.acadelys.aia.execution.domain.CodeRunStatus.RUNNING)
            """)
    int finalizeResult(@Param("publicId") String publicId, @Param("status") CodeRunStatus status,
            @Param("exitClass") String exitClass,
            @Param("compileResultJson") String compileResultJson,
            @Param("testResultJson") String testResultJson,
            @Param("logObjectKey") String logObjectKey, @Param("durationMs") Integer durationMs,
            @Param("memoryKb") Integer memoryKb, @Param("message") String message,
            @Param("now") LocalDateTime now);

    /** CANCELLED by the candidate while still QUEUED/RUNNING. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE CodeRun r
            SET r.status = com.acadelys.aia.execution.domain.CodeRunStatus.CANCELLED,
                r.message = :message, r.completedAt = :now, r.updatedAt = :now
            WHERE r.publicId = :publicId
              AND r.status IN (com.acadelys.aia.execution.domain.CodeRunStatus.QUEUED,
                               com.acadelys.aia.execution.domain.CodeRunStatus.RUNNING)
            """)
    int cancel(@Param("publicId") String publicId, @Param("message") String message,
            @Param("now") LocalDateTime now);

    /**
     * Stuck-run sweep: any run still non-terminal past the TTL becomes
     * SYSTEM_ERROR so a crashed runner never strands a candidate in RUNNING
     * forever (§53). The candidate then retries with a fresh run.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE CodeRun r
            SET r.status = com.acadelys.aia.execution.domain.CodeRunStatus.SYSTEM_ERROR,
                r.message = :message, r.completedAt = :now, r.updatedAt = :now
            WHERE r.status IN (com.acadelys.aia.execution.domain.CodeRunStatus.QUEUED,
                               com.acadelys.aia.execution.domain.CodeRunStatus.RUNNING)
              AND r.createdAt < :cutoff
            """)
    int expireStuck(@Param("cutoff") LocalDateTime cutoff, @Param("message") String message,
            @Param("now") LocalDateTime now);
}
