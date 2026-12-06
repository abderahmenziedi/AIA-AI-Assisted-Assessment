package com.acadelys.aia.candidate.infrastructure;

import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.candidate.domain.InvitationStatus;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Application persistence. Org-scoped by construction: no lookup resolves
 * an application without proving organization ownership (§11.4).
 */
public interface ApplicationRepository extends JpaRepository<Application, Long> {

    Optional<Application> findByPublicIdAndOrgId(String publicId, Long orgId);

    Optional<Application> findByJobIdAndCandidateId(Long jobId, Long candidateId);

    List<Application> findByCandidateIdAndOrgIdOrderByCreatedAtDesc(Long candidateId, Long orgId);

    long countByOrgIdAndStatus(Long orgId, ApplicationStatus status);

    /**
     * Paged candidate list of one job, joined with candidate identity.
     * Filters: application status, case-insensitive candidate search and
     * the state of the CURRENT (latest) invitation — {@code invitation} is
     * one of ACTIVE / CONSUMED / EXPIRED / REVOKED / NONE, where EXPIRED
     * also matches active rows whose deadline has passed but whose lazy
     * transition has not been persisted yet.
     */
    @Query(value = """
            SELECT new com.acadelys.aia.candidate.infrastructure.ApplicationWithCandidate(a, c)
            FROM Application a
            JOIN Candidate c ON c.id = a.candidateId
            WHERE a.orgId = :orgId
              AND a.jobId = :jobId
              AND (:status IS NULL OR a.status = :status)
              AND (:search IS NULL
                OR LOWER(c.fullName) LIKE :search
                OR c.email LIKE :search)
              AND (:invitation IS NULL
                OR (:invitation = 'NONE' AND NOT EXISTS (
                        SELECT 1 FROM Invitation i0 WHERE i0.applicationId = a.id))
                OR (:invitation = 'ACTIVE' AND EXISTS (
                        SELECT 1 FROM Invitation i1
                        WHERE i1.applicationId = a.id
                          AND i1.id = (SELECT MAX(i2.id) FROM Invitation i2
                                       WHERE i2.applicationId = a.id)
                          AND i1.status IN :activeStatuses
                          AND i1.expiresAt > :now))
                OR (:invitation = 'CONSUMED' AND EXISTS (
                        SELECT 1 FROM Invitation i3
                        WHERE i3.applicationId = a.id
                          AND i3.id = (SELECT MAX(i4.id) FROM Invitation i4
                                       WHERE i4.applicationId = a.id)
                          AND i3.status = com.acadelys.aia.candidate.domain.InvitationStatus.CONSUMED))
                OR (:invitation = 'REVOKED' AND EXISTS (
                        SELECT 1 FROM Invitation i5
                        WHERE i5.applicationId = a.id
                          AND i5.id = (SELECT MAX(i6.id) FROM Invitation i6
                                       WHERE i6.applicationId = a.id)
                          AND i5.status = com.acadelys.aia.candidate.domain.InvitationStatus.REVOKED))
                OR (:invitation = 'EXPIRED' AND EXISTS (
                        SELECT 1 FROM Invitation i7
                        WHERE i7.applicationId = a.id
                          AND i7.id = (SELECT MAX(i8.id) FROM Invitation i8
                                       WHERE i8.applicationId = a.id)
                          AND (i7.status = com.acadelys.aia.candidate.domain.InvitationStatus.EXPIRED
                            OR (i7.status IN :activeStatuses AND i7.expiresAt <= :now)))))
            """,
            countQuery = """
            SELECT COUNT(a)
            FROM Application a
            JOIN Candidate c ON c.id = a.candidateId
            WHERE a.orgId = :orgId
              AND a.jobId = :jobId
              AND (:status IS NULL OR a.status = :status)
              AND (:search IS NULL
                OR LOWER(c.fullName) LIKE :search
                OR c.email LIKE :search)
              AND (:invitation IS NULL
                OR (:invitation = 'NONE' AND NOT EXISTS (
                        SELECT 1 FROM Invitation i0 WHERE i0.applicationId = a.id))
                OR (:invitation = 'ACTIVE' AND EXISTS (
                        SELECT 1 FROM Invitation i1
                        WHERE i1.applicationId = a.id
                          AND i1.id = (SELECT MAX(i2.id) FROM Invitation i2
                                       WHERE i2.applicationId = a.id)
                          AND i1.status IN :activeStatuses
                          AND i1.expiresAt > :now))
                OR (:invitation = 'CONSUMED' AND EXISTS (
                        SELECT 1 FROM Invitation i3
                        WHERE i3.applicationId = a.id
                          AND i3.id = (SELECT MAX(i4.id) FROM Invitation i4
                                       WHERE i4.applicationId = a.id)
                          AND i3.status = com.acadelys.aia.candidate.domain.InvitationStatus.CONSUMED))
                OR (:invitation = 'REVOKED' AND EXISTS (
                        SELECT 1 FROM Invitation i5
                        WHERE i5.applicationId = a.id
                          AND i5.id = (SELECT MAX(i6.id) FROM Invitation i6
                                       WHERE i6.applicationId = a.id)
                          AND i5.status = com.acadelys.aia.candidate.domain.InvitationStatus.REVOKED))
                OR (:invitation = 'EXPIRED' AND EXISTS (
                        SELECT 1 FROM Invitation i7
                        WHERE i7.applicationId = a.id
                          AND i7.id = (SELECT MAX(i8.id) FROM Invitation i8
                                       WHERE i8.applicationId = a.id)
                          AND (i7.status = com.acadelys.aia.candidate.domain.InvitationStatus.EXPIRED
                            OR (i7.status IN :activeStatuses AND i7.expiresAt <= :now)))))
            """)
    Page<ApplicationWithCandidate> searchByJob(@Param("orgId") Long orgId,
            @Param("jobId") Long jobId,
            @Param("status") ApplicationStatus status,
            @Param("search") String loweredLikePattern,
            @Param("invitation") String invitation,
            @Param("activeStatuses") Collection<InvitationStatus> activeStatuses,
            @Param("now") LocalDateTime now,
            Pageable pageable);

    /** Application counts per job, addressed by job public ids (org-scoped). */
    @Query("""
            SELECT new com.acadelys.aia.candidate.infrastructure.JobApplicationCount(
                j.publicId, COUNT(a))
            FROM Application a, com.acadelys.aia.job.domain.Job j
            WHERE j.id = a.jobId
              AND a.orgId = :orgId
              AND j.publicId IN :jobPublicIds
            GROUP BY j.publicId
            """)
    List<JobApplicationCount> countByJobPublicIds(@Param("orgId") Long orgId,
            @Param("jobPublicIds") Collection<String> jobPublicIds);
}
