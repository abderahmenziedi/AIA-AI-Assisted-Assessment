package com.acadelys.aia.question.infrastructure;

import com.acadelys.aia.question.domain.Skill;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Skill persistence. Org-scoped by construction — no lookup resolves a
 * skill without proving organization ownership (tenant isolation §11.4).
 */
public interface SkillRepository extends JpaRepository<Skill, Long> {

    Optional<Skill> findByPublicIdAndOrgId(String publicId, Long orgId);

    Optional<Skill> findByOrgIdAndSlug(Long orgId, String slug);

    List<Skill> findByIdInAndOrgId(List<Long> ids, Long orgId);

    /** Name search over the org's taxonomy, active first, stable order. */
    @Query("""
            SELECT s FROM Skill s
            WHERE s.orgId = :orgId
              AND (:search IS NULL OR LOWER(s.name) LIKE :search)
              AND (:includeArchived = TRUE OR s.archivedAt IS NULL)
            ORDER BY s.name ASC, s.id ASC
            """)
    List<Skill> search(@Param("orgId") Long orgId,
            @Param("search") String loweredLikePattern,
            @Param("includeArchived") boolean includeArchived);
}
