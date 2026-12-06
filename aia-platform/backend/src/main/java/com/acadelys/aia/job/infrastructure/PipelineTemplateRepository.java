package com.acadelys.aia.job.infrastructure;

import com.acadelys.aia.job.domain.PipelineTemplate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Pipeline templates: org-owned rows plus future system templates (org NULL). */
public interface PipelineTemplateRepository extends JpaRepository<PipelineTemplate, Long> {

    List<PipelineTemplate> findByOrgIdOrderByCreatedAtDesc(Long orgId);

    Optional<PipelineTemplate> findByPublicIdAndOrgId(String publicId, Long orgId);
}
