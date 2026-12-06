package com.acadelys.aia.question.infrastructure;

import com.acadelys.aia.question.domain.CodeTask;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Per-language code material of CODE/DEBUG versions. */
public interface CodeTaskRepository extends JpaRepository<CodeTask, Long> {

    List<CodeTask> findByQuestionVersionIdOrderByLanguageAsc(Long questionVersionId);

    List<CodeTask> findByQuestionVersionIdIn(List<Long> questionVersionIds);

    /** Immediate bulk delete: replacement rows may reuse the unique key. */
    @Modifying
    @Query("DELETE FROM CodeTask t WHERE t.questionVersionId = :versionId")
    void deleteByQuestionVersionId(@Param("versionId") Long versionId);
}
