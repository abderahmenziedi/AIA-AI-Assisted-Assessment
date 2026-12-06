package com.acadelys.aia.question.infrastructure;

import com.acadelys.aia.question.domain.QuestionTag;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Normalized head tags. */
public interface QuestionTagRepository extends JpaRepository<QuestionTag, Long> {

    List<QuestionTag> findByQuestionId(Long questionId);

    List<QuestionTag> findByQuestionIdIn(List<Long> questionIds);

    /** Immediate bulk delete: replacement rows may reuse the unique key. */
    @Modifying
    @Query("DELETE FROM QuestionTag t WHERE t.questionId = :questionId")
    void deleteByQuestionId(@Param("questionId") Long questionId);
}
