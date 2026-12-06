package com.acadelys.aia.scoring.infrastructure;

import com.acadelys.aia.scoring.domain.QuestionScore;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Per-question outcomes of score results (immutable rows). */
public interface QuestionScoreRepository extends JpaRepository<QuestionScore, Long> {

    List<QuestionScore> findByScoreResultIdOrderByIdAsc(Long scoreResultId);
}
