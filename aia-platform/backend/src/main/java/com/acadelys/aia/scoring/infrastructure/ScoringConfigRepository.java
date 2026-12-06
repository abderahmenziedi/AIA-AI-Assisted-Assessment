package com.acadelys.aia.scoring.infrastructure;

import com.acadelys.aia.scoring.domain.ScoringConfig;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Append-only scoring configuration versions of a job. */
public interface ScoringConfigRepository extends JpaRepository<ScoringConfig, Long> {

    Optional<ScoringConfig> findFirstByJobIdOrderByVersionNoDesc(Long jobId);

    Optional<ScoringConfig> findByJobIdAndVersionNo(Long jobId, int versionNo);
}
