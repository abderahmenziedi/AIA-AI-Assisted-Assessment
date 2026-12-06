package com.acadelys.aia.job.infrastructure;

import com.acadelys.aia.job.domain.PipelineStep;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Steps of pipeline versions. Only DRAFT versions' steps are ever deleted. */
public interface PipelineStepRepository extends JpaRepository<PipelineStep, Long> {

    List<PipelineStep> findByPipelineVersionIdOrderByOrderIdxAsc(Long pipelineVersionId);

    /** Bulk load for several versions at once (avoids N+1 on version lists). */
    List<PipelineStep> findByPipelineVersionIdInOrderByPipelineVersionIdAscOrderIdxAsc(
            Collection<Long> pipelineVersionIds);

    @Modifying
    @Query("DELETE FROM PipelineStep s WHERE s.pipelineVersionId = :versionId")
    void deleteByPipelineVersionId(@Param("versionId") Long versionId);
}
