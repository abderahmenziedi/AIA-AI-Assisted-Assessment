package com.acadelys.aia.liveinterview.infrastructure;

import com.acadelys.aia.liveinterview.domain.LiveEvent;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for live interview events (P14 §3).
 */
public interface LiveEventRepository extends JpaRepository<LiveEvent, Long> {

    List<LiveEvent> findByLiveInterviewIdOrderByCreatedAtAsc(Long liveInterviewId);

    List<LiveEvent> findByLiveInterviewIdAndEventTypeOrderByCreatedAtAsc(Long liveInterviewId, String eventType);

    int countByLiveInterviewId(Long liveInterviewId);
}
