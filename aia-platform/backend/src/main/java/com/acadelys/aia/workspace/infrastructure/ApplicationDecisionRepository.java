package com.acadelys.aia.workspace.infrastructure;

import com.acadelys.aia.workspace.domain.ApplicationDecision;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Append-only decision persistence. Rows are never updated or deleted. */
public interface ApplicationDecisionRepository extends JpaRepository<ApplicationDecision, Long> {

    /** Full decision history of one application, newest first. */
    List<ApplicationDecision> findByApplicationIdOrderByIdDesc(Long applicationId);

    /** The CURRENT decision — the latest recorded row. */
    Optional<ApplicationDecision> findFirstByApplicationIdOrderByIdDesc(Long applicationId);

    /** Latest decision per application — bulk lookup for list enrichment. */
    @Query("""
            SELECT d FROM ApplicationDecision d
            WHERE d.id IN (
                SELECT MAX(d2.id) FROM ApplicationDecision d2
                WHERE d2.applicationId IN :applicationIds
                GROUP BY d2.applicationId)
            """)
    List<ApplicationDecision> findLatestByApplicationIds(
            @Param("applicationIds") Collection<Long> applicationIds);
}
