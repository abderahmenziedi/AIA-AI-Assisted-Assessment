package com.acadelys.aia.liveinterview.infrastructure;

import com.acadelys.aia.liveinterview.domain.LiveNote;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for live interview notes (P14 §11).
 */
public interface LiveNoteRepository extends JpaRepository<LiveNote, Long> {

    Optional<LiveNote> findByPublicId(String publicId);

    Optional<LiveNote> findByPublicIdAndLiveInterviewId(String publicId, Long liveInterviewId);

    List<LiveNote> findByLiveInterviewIdOrderByCreatedAtAsc(Long liveInterviewId);

    List<LiveNote> findByLiveInterviewIdAndStepIdOrderByCreatedAtAsc(Long liveInterviewId, Long stepId);

    List<LiveNote> findByLiveInterviewIdAndAuthorUserIdOrderByCreatedAtAsc(Long liveInterviewId, Long authorUserId);

    int countByLiveInterviewId(Long liveInterviewId);
}
