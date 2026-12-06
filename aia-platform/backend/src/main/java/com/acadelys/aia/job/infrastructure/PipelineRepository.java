package com.acadelys.aia.job.infrastructure;

import com.acadelys.aia.job.domain.Pipeline;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Pipeline head persistence — org-scoped lookups only. */
public interface PipelineRepository extends JpaRepository<Pipeline, Long> {

    Optional<Pipeline> findByPublicIdAndOrgId(String publicId, Long orgId);

    Optional<Pipeline> findByJobIdAndOrgId(Long jobId, Long orgId);

    /** Bulk load for the job list (avoids one pipeline query per row). */
    List<Pipeline> findByJobIdIn(Collection<Long> jobIds);

    boolean existsByJobId(Long jobId);
}
