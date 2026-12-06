package com.acadelys.aia.scoring.infrastructure;

import com.acadelys.aia.scoring.domain.ScoreEvidence;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Evidence links of score results (immutable rows). */
public interface ScoreEvidenceRepository extends JpaRepository<ScoreEvidence, Long> {

    List<ScoreEvidence> findByScoreResultIdOrderByIdAsc(Long scoreResultId);
}
