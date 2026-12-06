package com.acadelys.aia.job.infrastructure;

import com.acadelys.aia.job.domain.PipelineVersion;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Pipeline version persistence. Versions are never deleted once published. */
public interface PipelineVersionRepository extends JpaRepository<PipelineVersion, Long> {

    List<PipelineVersion> findByPipelineIdOrderByVersionNoDesc(Long pipelineId);

    Optional<PipelineVersion> findByPipelineIdAndVersionNo(Long pipelineId, int versionNo);

    Optional<PipelineVersion> findFirstByPipelineIdAndStatus(Long pipelineId, PipelineVersion.Status status);

    @Query("SELECT COALESCE(MAX(v.versionNo), 0) FROM PipelineVersion v WHERE v.pipelineId = :pipelineId")
    int maxVersionNo(@Param("pipelineId") Long pipelineId);
}
