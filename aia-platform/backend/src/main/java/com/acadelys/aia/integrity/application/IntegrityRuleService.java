package com.acadelys.aia.integrity.application;

import com.acadelys.aia.integrity.domain.IntegrityRule;
import com.acadelys.aia.integrity.infrastructure.IntegrityRuleRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/**
 * Lazily seeds the four default integrity rules the first time an
 * organization uses integrity features, and lets recruiters update
 * thresholds / enable flags afterwards.
 */
@Service
public class IntegrityRuleService {

    private final IntegrityRuleRepository ruleRepository;
    private final Clock clock;

    public IntegrityRuleService(IntegrityRuleRepository ruleRepository, Clock clock) {
        this.ruleRepository = ruleRepository;
        this.clock = clock;
    }

    @Transactional
    public void ensureDefaults(Long orgId) {
        if (!ruleRepository.findByOrgId(orgId).isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        for (IntegrityDefaults.DefaultRule d : IntegrityDefaults.defaults()) {
            ruleRepository.save(new IntegrityRule(UlidCreator.getUlid().toString(), orgId,
                    d.type(), true, d.threshold(), d.severity(), d.description()));
        }
    }
}
