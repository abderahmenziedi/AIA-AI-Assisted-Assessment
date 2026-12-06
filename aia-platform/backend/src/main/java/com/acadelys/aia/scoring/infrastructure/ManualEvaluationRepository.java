package com.acadelys.aia.scoring.infrastructure;

import com.acadelys.aia.scoring.domain.ManualEvaluation;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Reviewer rubric evaluations — one per (session, question). */
public interface ManualEvaluationRepository extends JpaRepository<ManualEvaluation, Long> {

    Optional<ManualEvaluation> findBySessionIdAndQuestionId(Long sessionId, Long questionId);

    List<ManualEvaluation> findBySessionId(Long sessionId);
}
