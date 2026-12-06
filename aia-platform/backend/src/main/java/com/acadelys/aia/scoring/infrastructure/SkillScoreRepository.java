package com.acadelys.aia.scoring.infrastructure;

import com.acadelys.aia.scoring.domain.SkillScore;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Per-skill aggregations of score results (immutable rows). */
public interface SkillScoreRepository extends JpaRepository<SkillScore, Long> {

    List<SkillScore> findByScoreResultIdOrderByIdAsc(Long scoreResultId);
}
