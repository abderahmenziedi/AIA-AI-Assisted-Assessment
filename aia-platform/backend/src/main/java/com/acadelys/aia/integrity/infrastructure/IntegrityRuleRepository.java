package com.acadelys.aia.integrity.infrastructure;

import com.acadelys.aia.integrity.domain.IntegrityRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface IntegrityRuleRepository extends JpaRepository<IntegrityRule, Long> {

    List<IntegrityRule> findByOrgId(Long orgId);

    Optional<IntegrityRule> findByOrgIdAndRuleType(Long orgId, String ruleType);
}
