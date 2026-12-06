package com.acadelys.aia.job.infrastructure;

import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.domain.JobStatus;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Job persistence. Every query is org-scoped by construction: there is no
 * lookup by public id alone, so a job can never be resolved without proving
 * organization ownership first (tenant isolation, architecture doc §11.4).
 */
public interface JobRepository extends JpaRepository<Job, Long> {

    Optional<Job> findByPublicIdAndOrgId(String publicId, Long orgId);

    /**
     * Paged recruiter list: optional status filter, optional title search,
     * archived/active partition. Ordering comes from the pageable (the
     * service appends a deterministic id tiebreaker).
     */
    @Query("""
            SELECT j FROM Job j
            WHERE j.orgId = :orgId
              AND (:status IS NULL OR j.status = :status)
              AND (:search IS NULL OR LOWER(j.title) LIKE :search)
              AND ((:archived = TRUE AND j.archivedAt IS NOT NULL)
                OR (:archived = FALSE AND j.archivedAt IS NULL))
            """)
    Page<Job> search(@Param("orgId") Long orgId,
            @Param("status") JobStatus status,
            @Param("search") String loweredLikePattern,
            @Param("archived") boolean archived,
            Pageable pageable);
}
