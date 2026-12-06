package com.acadelys.aia.liveinterview.infrastructure;

import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.domain.LiveInterviewStatus;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for live interview persistence (P14 §3).
 */
public interface LiveInterviewRepository extends JpaRepository<LiveInterview, Long> {

    Optional<LiveInterview> findByPublicId(String publicId);

    Optional<LiveInterview> findByRoomLinkHash(String roomLinkHash);

    Optional<LiveInterview> findByPublicIdAndOrgId(String publicId, Long orgId);

    Optional<LiveInterview> findByApplicationIdAndStatusIn(Long applicationId, Set<LiveInterviewStatus> statuses);

    List<LiveInterview> findByApplicationIdOrderByCreatedAtDesc(Long applicationId);

    List<LiveInterview> findByOrgIdAndStatusInOrderByScheduledAtAsc(Long orgId, Set<LiveInterviewStatus> statuses);

    @Query("SELECT li FROM LiveInterview li WHERE li.orgId = :orgId ORDER BY li.createdAt DESC")
    List<LiveInterview> findByOrgIdOrderByCreatedAtDesc(@Param("orgId") Long orgId);

    @Modifying
    @Query("UPDATE LiveInterview li SET li.status = :newStatus, li.updatedAt = CURRENT_TIMESTAMP "
            + "WHERE li.id = :id AND li.status = :expectedStatus")
    int updateStatus(@Param("id") Long id, @Param("expectedStatus") LiveInterviewStatus expectedStatus,
            @Param("newStatus") LiveInterviewStatus newStatus);

    boolean existsByApplicationIdAndStatusIn(Long applicationId, Set<LiveInterviewStatus> statuses);
}
