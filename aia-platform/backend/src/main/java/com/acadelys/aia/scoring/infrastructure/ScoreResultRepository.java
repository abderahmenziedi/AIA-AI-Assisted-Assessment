package com.acadelys.aia.scoring.infrastructure;

import com.acadelys.aia.scoring.domain.ScoreResult;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Immutable score results. There are deliberately NO update queries here —
 * a result row is written once; recalculation inserts a new row and the
 * highest id per session is the current result.
 */
public interface ScoreResultRepository extends JpaRepository<ScoreResult, Long> {

    Optional<ScoreResult> findFirstBySessionIdOrderByIdDesc(Long sessionId);

    List<ScoreResult> findBySessionIdOrderByIdDesc(Long sessionId);

    long countBySessionId(Long sessionId);

    /** Current (latest) result of one application — P10 workspace summary. */
    Optional<ScoreResult> findFirstByApplicationIdOrderByIdDesc(Long applicationId);

    /** All calculations of one application, oldest first — P10 timeline. */
    List<ScoreResult> findByApplicationIdOrderByIdAsc(Long applicationId);
}
