package com.acadelys.aia.scoring.infrastructure;

import com.acadelys.aia.scoring.domain.ScoreOverride;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Verdict overrides — at most one per score result (DB-enforced). */
public interface ScoreOverrideRepository extends JpaRepository<ScoreOverride, Long> {

    Optional<ScoreOverride> findByScoreResultId(Long scoreResultId);
}
