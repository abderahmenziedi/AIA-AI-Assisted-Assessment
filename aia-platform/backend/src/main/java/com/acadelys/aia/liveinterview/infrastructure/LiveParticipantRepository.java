package com.acadelys.aia.liveinterview.infrastructure;

import com.acadelys.aia.liveinterview.domain.LiveParticipant;
import com.acadelys.aia.liveinterview.domain.ParticipantType;
import com.acadelys.aia.liveinterview.domain.PresenceStatus;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for live interview participants (P14 §3).
 */
public interface LiveParticipantRepository extends JpaRepository<LiveParticipant, Long> {

    List<LiveParticipant> findByLiveInterviewId(Long liveInterviewId);

    List<LiveParticipant> findByLiveInterviewIdAndPresenceStatusIn(Long liveInterviewId,
            Set<PresenceStatus> statuses);

    Optional<LiveParticipant> findByLiveInterviewIdAndUserId(Long liveInterviewId, Long userId);

    Optional<LiveParticipant> findByLiveInterviewIdAndCandidateId(Long liveInterviewId, Long candidateId);

    Optional<LiveParticipant> findByConnectionId(String connectionId);

    @Query("SELECT p FROM LiveParticipant p WHERE p.liveInterviewId = :interviewId "
            + "AND p.participantType = :type AND p.presenceStatus IN :statuses")
    List<LiveParticipant> findActiveByType(@Param("interviewId") Long interviewId,
            @Param("type") ParticipantType type, @Param("statuses") Set<PresenceStatus> statuses);

    @Modifying
    @Query("UPDATE LiveParticipant p SET p.presenceStatus = :status, p.lastSeenAt = CURRENT_TIMESTAMP "
            + "WHERE p.liveInterviewId = :interviewId AND p.presenceStatus IN :fromStatuses")
    int updateAllPresence(@Param("interviewId") Long interviewId,
            @Param("fromStatuses") Set<PresenceStatus> fromStatuses, @Param("status") PresenceStatus status);

    int countByLiveInterviewIdAndPresenceStatusIn(Long liveInterviewId, Set<PresenceStatus> statuses);
}
