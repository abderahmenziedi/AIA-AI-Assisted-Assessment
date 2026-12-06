package com.acadelys.aia.scoring.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.question.infrastructure.SkillRepository;
import com.acadelys.aia.scoring.api.dto.ScoreDtos;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.RubricCriterionDoc;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.RubricDoc;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.ScoringConfigDoc;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.SkillWeightDoc;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.ThresholdsDoc;
import com.acadelys.aia.scoring.domain.ScoringConfig;
import com.acadelys.aia.scoring.infrastructure.ScoringConfigRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned scoring configuration of a job (§7/§16). Configurations are
 * append-only: saving inserts version_no + 1 and NEVER touches historical
 * versions — old score results embed their own snapshot anyway. Version 0
 * means "built-in defaults, nothing configured yet".
 */
@Service
public class ScoringConfigService {

    /** A resolved configuration: version + effective document. */
    public record ResolvedConfig(int versionNo, ScoringConfigDoc doc) {
    }

    private static final BigDecimal MAX_PERCENT = new BigDecimal("100");

    private final ScoringConfigRepository configRepository;
    private final JobRepository jobRepository;
    private final SkillRepository skillRepository;
    private final ScoringJsonCodec json;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    public ScoringConfigService(ScoringConfigRepository configRepository,
            JobRepository jobRepository, SkillRepository skillRepository, ScoringJsonCodec json,
            AuditService auditService, CurrentContext currentContext, Clock clock) {
        this.configRepository = configRepository;
        this.jobRepository = jobRepository;
        this.skillRepository = skillRepository;
        this.json = json;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /** Latest effective configuration of one job (defaults when none). */
    @Transactional(readOnly = true)
    public ResolvedConfig latest(Long jobId) {
        return configRepository.findFirstByJobIdOrderByVersionNoDesc(jobId)
                .map(config -> new ResolvedConfig(config.getVersionNo(),
                        ScoringJsonCodec.effectiveConfig(json.readConfig(config.getConfigJson()))))
                .orElseGet(() -> new ResolvedConfig(0,
                        ScoringJsonCodec.effectiveConfig(null)));
    }

    /** Recruiter view of one job's effective configuration. */
    @Transactional(readOnly = true)
    public ScoreDtos.ScoringConfigView view(String jobPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        Job job = requireJob(jobPublicId, orgId);
        ResolvedConfig resolved = latest(job.getId());
        return toView(resolved, orgId);
    }

    /** Creates the next configuration version after full validation. */
    @Transactional
    public ScoreDtos.ScoringConfigView update(String jobPublicId,
            ScoreDtos.ScoringConfigUpdateRequest request) {
        Long orgId = currentContext.requireOrganization().orgId();
        Long actorId = currentContext.requireUser().id();
        Job job = requireJob(jobPublicId, orgId);

        ScoringConfigDoc doc = validate(request, orgId);
        int nextVersion = configRepository.findFirstByJobIdOrderByVersionNoDesc(job.getId())
                .map(config -> config.getVersionNo() + 1).orElse(1);
        LocalDateTime now = LocalDateTime.now(clock);
        configRepository.save(ScoringConfig.create(UlidCreator.getUlid().toString(), orgId,
                job.getId(), nextVersion, json.write(doc), actorId, now));

        auditService.recordEntityEvent(AuditActions.SCORING_CONFIG_UPDATED, actorId, orgId,
                "SCORING_CONFIG", job.getPublicId(), Map.of("version", nextVersion));
        return toView(new ResolvedConfig(nextVersion, ScoringJsonCodec.effectiveConfig(doc)),
                orgId);
    }

    // ------------------------------------------------------------------
    // Validation — reject early, never silently "fix" recruiter input
    // ------------------------------------------------------------------

    private ScoringConfigDoc validate(ScoreDtos.ScoringConfigUpdateRequest request, Long orgId) {
        if (request == null) {
            throw invalid("A configuration body is required.");
        }

        List<SkillWeightDoc> weights = null;
        if (request.skillWeights() != null && !request.skillWeights().isEmpty()) {
            Set<String> seen = new HashSet<>();
            BigDecimal sum = BigDecimal.ZERO;
            for (ScoreDtos.SkillWeightInput input : request.skillWeights()) {
                if (input.skillId() == null || input.weight() == null) {
                    throw invalid("Every skill weight needs a skillId and a weight.");
                }
                if (input.weight().signum() < 0) {
                    throw invalid("Skill weights must be >= 0.");
                }
                if (!seen.add(input.skillId())) {
                    throw invalid("Duplicate skill in the weight configuration.");
                }
                skillRepository.findByPublicIdAndOrgId(input.skillId(), orgId)
                        .orElseThrow(() -> invalid(
                                "Unknown skill in the weight configuration."));
                sum = sum.add(input.weight());
            }
            if (sum.signum() <= 0) {
                throw invalid("The total skill weight must be greater than zero.");
            }
            weights = request.skillWeights().stream()
                    .map(input -> new SkillWeightDoc(input.skillId(), input.weight()))
                    .toList();
        }

        ThresholdsDoc thresholds = null;
        if (request.thresholds() != null) {
            BigDecimal hire = request.thresholds().hire();
            BigDecimal maybe = request.thresholds().maybe();
            if (hire == null || maybe == null) {
                throw invalid("Both thresholds (hire, maybe) are required.");
            }
            if (maybe.signum() < 0 || hire.compareTo(MAX_PERCENT) > 0
                    || hire.compareTo(maybe) <= 0) {
                throw invalid("Thresholds must satisfy 0 <= maybe < hire <= 100.");
            }
            thresholds = new ThresholdsDoc(hire, maybe);
        }

        if (request.defaultPoints() != null
                && (request.defaultPoints() < 1 || request.defaultPoints() > 1000)) {
            throw invalid("defaultPoints must be between 1 and 1000.");
        }

        RubricDoc rubric = null;
        if (request.rubric() != null && !request.rubric().isEmpty()) {
            Set<String> ids = new HashSet<>();
            BigDecimal weightSum = BigDecimal.ZERO;
            for (ScoreDtos.RubricCriterionInput input : request.rubric()) {
                if (input.id() == null || input.id().isBlank() || input.label() == null
                        || input.label().isBlank()) {
                    throw invalid("Every rubric criterion needs an id and a label.");
                }
                if (!ids.add(input.id())) {
                    throw invalid("Duplicate rubric criterion id.");
                }
                if (input.maxScore() == null || input.maxScore() < 1 || input.maxScore() > 100) {
                    throw invalid("Rubric maxScore must be between 1 and 100.");
                }
                if (input.weight() == null || input.weight().signum() <= 0) {
                    throw invalid("Rubric criterion weights must be > 0.");
                }
                weightSum = weightSum.add(input.weight());
            }
            if (weightSum.signum() <= 0) {
                throw invalid("The total rubric weight must be greater than zero.");
            }
            rubric = new RubricDoc(request.rubric().stream()
                    .map(input -> new RubricCriterionDoc(input.id(), input.label(),
                            input.description(), input.maxScore(), input.weight()))
                    .toList());
        }

        return new ScoringConfigDoc(weights, thresholds, request.defaultPoints(), rubric);
    }

    private ScoreDtos.ScoringConfigView toView(ResolvedConfig resolved, Long orgId) {
        ScoringConfigDoc doc = resolved.doc();
        List<ScoreDtos.SkillWeightView> weights = List.of();
        if (doc.skillWeights() != null) {
            weights = doc.skillWeights().stream()
                    .map(weight -> new ScoreDtos.SkillWeightView(weight.skillId(),
                            skillRepository.findByPublicIdAndOrgId(weight.skillId(), orgId)
                                    .map(Skill::getName).orElse("Unknown skill"),
                            weight.weight()))
                    .toList();
        }
        return new ScoreDtos.ScoringConfigView(resolved.versionNo(), weights,
                new ScoreDtos.ThresholdsView(doc.thresholds().hire(), doc.thresholds().maybe()),
                doc.defaultPoints(),
                doc.rubric().criteria().stream()
                        .map(criterion -> new ScoreDtos.RubricCriterionView(criterion.id(),
                                criterion.label(), criterion.description(), criterion.maxScore(),
                                criterion.weight()))
                        .toList());
    }

    private Job requireJob(String jobPublicId, Long orgId) {
        return jobRepository.findByPublicIdAndOrgId(jobPublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND,
                        "The job does not exist in this organization."));
    }

    private ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                ErrorCodes.SCORING_CONFIG_INVALID, message);
    }
}
