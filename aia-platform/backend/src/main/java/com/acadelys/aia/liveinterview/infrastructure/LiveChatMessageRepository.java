package com.acadelys.aia.liveinterview.infrastructure;

import com.acadelys.aia.liveinterview.domain.LiveChatMessage;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for live interview chat messages (P14 §12).
 */
public interface LiveChatMessageRepository extends JpaRepository<LiveChatMessage, Long> {

    Optional<LiveChatMessage> findByPublicId(String publicId);

    List<LiveChatMessage> findByLiveInterviewIdOrderByCreatedAtAsc(Long liveInterviewId);

    List<LiveChatMessage> findByLiveInterviewIdOrderByCreatedAtDesc(Long liveInterviewId, Pageable pageable);

    int countByLiveInterviewId(Long liveInterviewId);
}
