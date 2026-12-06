package com.acadelys.aia.integrity.infrastructure;

import com.acadelys.aia.integrity.domain.IntegrityAlert;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface IntegrityAlertRepository extends JpaRepository<IntegrityAlert, Long> {

    List<IntegrityAlert> findByOrgIdOrderByCreatedAtDesc(Long orgId);

    List<IntegrityAlert> findBySessionIdOrderByCreatedAtDesc(Long sessionId);

    Optional<IntegrityAlert> findByPublicIdAndOrgId(String publicId, Long orgId);

    Optional<IntegrityAlert> findFirstBySessionIdAndRuleTypeAndStatusOrderByCreatedAtDesc(
            Long sessionId, String ruleType, String status);

    long countBySessionIdAndStatus(Long sessionId, String status);
}
