package com.acadelys.aia.liveinterview.infrastructure;

import com.acadelys.aia.liveinterview.domain.LiveInterviewDocument;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for the shared live-interview code document (B1).
 */
public interface LiveInterviewDocumentRepository extends JpaRepository<LiveInterviewDocument, Long> {

    Optional<LiveInterviewDocument> findByLiveInterviewId(Long liveInterviewId);
}