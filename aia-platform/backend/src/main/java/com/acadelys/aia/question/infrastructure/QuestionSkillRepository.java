package com.acadelys.aia.question.infrastructure;

import com.acadelys.aia.question.domain.QuestionSkill;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Weighted skill links of question versions. */
public interface QuestionSkillRepository extends JpaRepository<QuestionSkill, Long> {

    List<QuestionSkill> findByQuestionVersionId(Long questionVersionId);

    List<QuestionSkill> findByQuestionVersionIdIn(List<Long> questionVersionIds);

    /** Immediate bulk delete: replacement rows may reuse the unique key. */
    @Modifying
    @Query("DELETE FROM QuestionSkill s WHERE s.questionVersionId = :versionId")
    void deleteByQuestionVersionId(@Param("versionId") Long versionId);
}
