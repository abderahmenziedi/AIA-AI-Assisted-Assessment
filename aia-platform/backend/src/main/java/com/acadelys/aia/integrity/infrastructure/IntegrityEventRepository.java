package com.acadelys.aia.integrity.infrastructure;

import com.acadelys.aia.integrity.domain.IntegrityEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface IntegrityEventRepository extends JpaRepository<IntegrityEvent, Long> {

    long countBySessionIdAndEventTypeAndOccurredAtAfter(Long sessionId, String eventType,
            Instant after);

    @Query("select e.eventType, count(e) from IntegrityEvent e "
            + "where e.sessionId = :sessionId group by e.eventType")
    List<Object[]> countByEventType(@Param("sessionId") Long sessionId);
}
