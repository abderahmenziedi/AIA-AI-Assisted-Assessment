package com.acadelys.aia.candidate.infrastructure;

import com.acadelys.aia.candidate.domain.Candidate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Candidate persistence. Candidates are global identity rows (§11.5), so
 * every organization-facing query goes through the applications bridge:
 * an org can only ever resolve candidates it has at least one application
 * with. Email lookups always use the normalized form.
 */
public interface CandidateRepository extends JpaRepository<Candidate, Long> {

    Optional<Candidate> findByEmail(String normalizedEmail);

    /**
     * Org-scoped candidate resolution: succeeds only when the candidate has
     * an application inside the caller's organization (tenant isolation).
     */
    @Query("""
            SELECT c FROM Candidate c
            WHERE c.publicId = :publicId
              AND EXISTS (SELECT 1 FROM Application a
                          WHERE a.candidateId = c.id AND a.orgId = :orgId)
            """)
    Optional<Candidate> findVisibleByPublicId(@Param("publicId") String publicId,
            @Param("orgId") Long orgId);

    /**
     * Paged, searchable list of the candidates visible to one organization
     * (= having at least one application there). Search is case-insensitive
     * on name and email; the pattern is pre-lowered and LIKE-escaped.
     */
    @Query("""
            SELECT c FROM Candidate c
            WHERE EXISTS (SELECT 1 FROM Application a
                          WHERE a.candidateId = c.id AND a.orgId = :orgId)
              AND (:search IS NULL
                OR LOWER(c.fullName) LIKE :search
                OR c.email LIKE :search)
            """)
    Page<Candidate> searchVisible(@Param("orgId") Long orgId,
            @Param("search") String loweredLikePattern,
            Pageable pageable);

    /** Per-candidate application count and last activity inside one org. */
    @Query("""
            SELECT new com.acadelys.aia.candidate.infrastructure.CandidateOrgActivity(
                a.candidateId, COUNT(a), MAX(COALESCE(a.updatedAt, a.createdAt)))
            FROM Application a
            WHERE a.orgId = :orgId AND a.candidateId IN :candidateIds
            GROUP BY a.candidateId
            """)
    List<CandidateOrgActivity> orgActivity(@Param("orgId") Long orgId,
            @Param("candidateIds") Collection<Long> candidateIds);

    /** Number of distinct candidates visible to the organization. */
    @Query("SELECT COUNT(DISTINCT a.candidateId) FROM Application a WHERE a.orgId = :orgId")
    long countVisible(@Param("orgId") Long orgId);
}
