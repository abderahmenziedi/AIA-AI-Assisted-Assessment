package com.acadelys.aia.question.infrastructure;

import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Question head persistence. Org-scoped by construction (§11.4). The bank
 * search joins versions/tags/skills only through EXISTS subqueries so the
 * page stays a flat, index-backed head query (no row multiplication).
 */
public interface QuestionRepository extends JpaRepository<Question, Long> {

    Optional<Question> findByPublicIdAndOrgId(String publicId, Long orgId);

    List<Question> findByIdInAndOrgId(List<Long> ids, Long orgId);

    /**
     * Paged bank search. Text/difficulty match against the LATEST version
     * (draft or published — what the recruiter sees in the bank); lifecycle
     * derives from archived_at + current_version_id; tag and skill filters
     * are EXISTS subqueries against normalized identifiers.
     */
    @Query("""
            SELECT q FROM Question q
            WHERE q.orgId = :orgId
              AND (:type IS NULL OR q.type = :type)
              AND (:lifecycle IS NULL
                OR (:lifecycle = 'ARCHIVED' AND q.archivedAt IS NOT NULL)
                OR (:lifecycle = 'ACTIVE' AND q.archivedAt IS NULL AND q.currentVersionId IS NOT NULL)
                OR (:lifecycle = 'DRAFT' AND q.archivedAt IS NULL AND q.currentVersionId IS NULL))
              AND (:lifecycle IS NOT NULL OR q.archivedAt IS NULL)
              AND (:tag IS NULL OR EXISTS (
                    SELECT 1 FROM QuestionTag t
                    WHERE t.questionId = q.id AND t.tag = :tag))
              AND (:search IS NULL OR EXISTS (
                    SELECT 1 FROM QuestionVersion v
                    WHERE v.questionId = q.id
                      AND v.versionNo = (SELECT MAX(v2.versionNo) FROM QuestionVersion v2
                                         WHERE v2.questionId = q.id)
                      AND LOWER(v.title) LIKE :search))
              AND (:difficulty IS NULL OR EXISTS (
                    SELECT 1 FROM QuestionVersion v
                    WHERE v.questionId = q.id
                      AND v.versionNo = (SELECT MAX(v2.versionNo) FROM QuestionVersion v2
                                         WHERE v2.questionId = q.id)
                      AND v.difficulty = :difficulty))
              AND (:skillId IS NULL OR EXISTS (
                    SELECT 1 FROM QuestionSkill qs JOIN QuestionVersion v ON qs.questionVersionId = v.id
                    WHERE v.questionId = q.id
                      AND v.versionNo = (SELECT MAX(v2.versionNo) FROM QuestionVersion v2
                                         WHERE v2.questionId = q.id)
                      AND qs.skillId = :skillId))
            """)
    Page<Question> search(@Param("orgId") Long orgId,
            @Param("type") QuestionType type,
            @Param("lifecycle") String lifecycle,
            @Param("search") String loweredLikePattern,
            @Param("difficulty") Integer difficulty,
            @Param("skillId") Long skillId,
            @Param("tag") String tag,
            Pageable pageable);
}
