package com.acadelys.aia.question.infrastructure;

import com.acadelys.aia.question.domain.PipelineStepQuestion;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Pinned question bindings of pipeline steps. */
public interface PipelineStepQuestionRepository extends JpaRepository<PipelineStepQuestion, Long> {

    List<PipelineStepQuestion> findByPipelineVersionStepIdOrderByOrderIdxAsc(Long stepId);

    List<PipelineStepQuestion> findByPipelineVersionStepIdInOrderByPipelineVersionStepIdAscOrderIdxAsc(
            List<Long> stepIds);

    void deleteByPipelineVersionStepIdIn(List<Long> stepIds);

    boolean existsByQuestionId(Long questionId);
}
