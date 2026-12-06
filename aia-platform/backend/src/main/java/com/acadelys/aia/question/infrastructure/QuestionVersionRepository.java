package com.acadelys.aia.question.infrastructure;

import com.acadelys.aia.question.domain.QuestionVersion;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Question version persistence (append-only history). */
public interface QuestionVersionRepository extends JpaRepository<QuestionVersion, Long> {

    List<QuestionVersion> findByQuestionIdOrderByVersionNoDesc(Long questionId);

    List<QuestionVersion> findByQuestionIdInOrderByVersionNoDesc(List<Long> questionIds);

    Optional<QuestionVersion> findByQuestionIdAndVersionNo(Long questionId, int versionNo);

    Optional<QuestionVersion> findFirstByQuestionIdAndStatus(Long questionId,
            QuestionVersion.Status status);

    @Query("SELECT COALESCE(MAX(v.versionNo), 0) FROM QuestionVersion v WHERE v.questionId = :questionId")
    int maxVersionNo(@Param("questionId") Long questionId);
}
