package com.acadelys.aia.scoring.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.question.application.QuestionJsonCodec;
import com.acadelys.aia.scoring.api.dto.ScoreDtos;
import com.acadelys.aia.scoring.application.ApplicationScoreResolver.ScoringTarget;
import com.acadelys.aia.scoring.application.ScoringConfigService.ResolvedConfig;
import com.acadelys.aia.scoring.application.ScoringEvidenceLoader.EvidenceBundle;
import com.acadelys.aia.scoring.application.ScoringEvidenceLoader.QuestionEvidence;
import com.acadelys.aia.scoring.application.SkillAggregationService.Aggregation;
import com.acadelys.aia.scoring.application.SkillAggregationService.QuestionContribution;
import com.acadelys.aia.scoring.application.SkillAggregationService.SkillAggregate;
import com.acadelys.aia.scoring.application.rules.EvaluationInput;
import com.acadelys.aia.scoring.application.rules.QuestionEvaluation;
import com.acadelys.aia.scoring.application.rules.QuestionScoringRule;
import com.acadelys.aia.scoring.application.rules.ScoreMath;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.QuestionScore;
import com.acadelys.aia.scoring.domain.ScoreEvidence;
import com.acadelys.aia.scoring.domain.ScoreOverride;
import com.acadelys.aia.scoring.domain.ScoreResult;
import com.acadelys.aia.scoring.domain.ScoreResultStatus;
import com.acadelys.aia.scoring.domain.ScoringMethod;
import com.acadelys.aia.scoring.domain.SkillScore;
import com.acadelys.aia.scoring.domain.Verdict;
import com.acadelys.aia.scoring.infrastructure.QuestionScoreRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreEvidenceRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreOverrideRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreResultRepository;
import com.acadelys.aia.scoring.infrastructure.SkillScoreRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The calculation orchestrator (§5): loads immutable evidence, resolves
 * the versioned configuration, runs the explicit rules, aggregates skills,
 * applies attributed penalties, derives the verdict and persists ONE new
 * immutable result — question scores, skill scores and evidence links
 * included — in a single transaction.
 *
 * <p>Determinism (§3): every input is frozen data; the rules and the
 * aggregation are pure; ordering is fixed (steps by order, questions by
 * frozen index, skills by slug). Running the same calculation twice
 * produces byte-identical numbers.</p>
 */
@Service
public class ScoreCalculationService {

    private static final int MAX_PENALTY_REASON = 300;

    private final ApplicationScoreResolver resolver;
    private final ScoringEvidenceLoader evidenceLoader;
    private final ScoringConfigService configService;
    private final SkillAggregationService aggregationService;
    private final VerdictService verdictService;
    private final List<QuestionScoringRule> rules;
    private final QuestionJsonCodec questionJson;
    private final ScoringJsonCodec json;
    private final ScoreResultRepository resultRepository;
    private final QuestionScoreRepository questionScoreRepository;
    private final SkillScoreRepository skillScoreRepository;
    private final ScoreEvidenceRepository evidenceRepository;
    private final ScoreOverrideRepository overrideRepository;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public ScoreCalculationService(ApplicationScoreResolver resolver,
            ScoringEvidenceLoader evidenceLoader, ScoringConfigService configService,
            SkillAggregationService aggregationService, VerdictService verdictService,
            List<QuestionScoringRule> rules, QuestionJsonCodec questionJson,
            ScoringJsonCodec json, ScoreResultRepository resultRepository,
            QuestionScoreRepository questionScoreRepository,
            SkillScoreRepository skillScoreRepository, ScoreEvidenceRepository evidenceRepository,
            ScoreOverrideRepository overrideRepository, AuditService auditService,
            CurrentContext currentContext, Clock clock) {
        this.resolver = resolver;
        this.evidenceLoader = evidenceLoader;
        this.configService = configService;
        this.aggregationService = aggregationService;
        this.verdictService = verdictService;
        this.rules = rules;
        this.questionJson = questionJson;
        this.json = json;
        this.resultRepository = resultRepository;
        this.questionScoreRepository = questionScoreRepository;
        this.skillScoreRepository = skillScoreRepository;
        this.evidenceRepository = evidenceRepository;
        this.overrideRepository = overrideRepository;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /**
     * First calculation of an application. 409 when a result already
     * exists — recalculation is a separate, separately-permissioned
     * operation.
     */
    @Transactional
    public ScoreResult calculate(String applicationPublicId) {
        ScoringTarget target = resolver.resolveScorable(applicationPublicId);
        if (resultRepository.countBySessionId(target.session().getId()) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.SCORE_ALREADY_EXISTS,
                    "A score already exists. Use recalculation to create a new version.");
        }
        return perform(target, List.of(), AuditActions.SCORE_CALCULATED);
    }

    /**
     * Recalculation (§24): same immutable evidence, the CURRENT scoring
     * configuration, optional explicit penalties — and a brand-new result
     * row. Historical results stay untouched forever.
     */
    @Transactional
    public ScoreResult recalculate(String applicationPublicId,
            ScoreDtos.RecalculateRequest request) {
        ScoringTarget target = resolver.resolveScorable(applicationPublicId);
        List<ScoringJsonCodec.PenaltyDoc> penalties = validatePenalties(request);
        return perform(target, penalties, AuditActions.SCORE_RECALCULATED);
    }

    /**
     * Recruiter verdict override of the CURRENT result (§26): original
     * verdict preserved, reason mandatory, one override per result,
     * audited.
     */
    @Transactional
    public ScoreOverride override(String applicationPublicId, ScoreDtos.OverrideRequest request) {
        ScoringTarget target = resolver.resolve(applicationPublicId);
        ScoreResult result = resultRepository
                .findFirstBySessionIdOrderByIdDesc(target.session().getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.SCORE_NOT_FOUND, "No score exists to override."));

        if (request == null || request.reason() == null || request.reason().isBlank()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    "An override requires an explicit reason.");
        }
        Verdict newVerdict = parseVerdict(request.verdict());
        if (newVerdict == Verdict.MANUAL_REVIEW) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    "MANUAL_REVIEW is not an assignable verdict.");
        }
        if (overrideRepository.findByScoreResultId(result.getId()).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.OVERRIDE_ALREADY_EXISTS,
                    "This result is already overridden. Recalculate to start fresh.");
        }

        Long actorId = currentContext.requireUser().id();
        ScoreOverride override = overrideRepository.save(ScoreOverride.create(
                UlidCreator.getUlid().toString(), target.orgId(), result.getId(),
                result.getVerdict() == null ? Verdict.MANUAL_REVIEW : result.getVerdict(),
                newVerdict, request.reason().trim(), actorId, LocalDateTime.now(clock)));

        auditService.recordEntityEvent(AuditActions.MANUAL_SCORE_OVERRIDE, actorId,
                target.orgId(), "SCORE_RESULT", result.getPublicId(),
                Map.of("originalVerdict", override.getOriginalVerdict().name(),
                        "newVerdict", newVerdict.name()));
        return override;
    }

    // ------------------------------------------------------------------
    // The calculation itself
    // ------------------------------------------------------------------

    private ScoreResult perform(ScoringTarget target,
            List<ScoringJsonCodec.PenaltyDoc> penalties, String successAction) {
        Long actorId = currentContext.user()
                .map(user -> user.id()).orElse(null);
        auditService.recordEntityEvent(AuditActions.SCORE_CALCULATION_STARTED, actorId,
                target.orgId(), "SESSION", target.session().getPublicId(), Map.of());

        EvidenceBundle bundle = evidenceLoader.load(target.session());
        ResolvedConfig config = configService.latest(target.application().getJobId());
        int defaultPoints = config.doc().defaultPoints();

        List<QuestionContribution> contributions = new ArrayList<>();
        List<QuestionEvidence> evidences = bundle.questions();
        List<QuestionEvaluation> evaluations = new ArrayList<>();
        for (QuestionEvidence evidence : evidences) {
            QuestionEvaluation evaluation = evaluate(evidence, defaultPoints);
            evaluations.add(evaluation);
            contributions.add(new QuestionContribution(evaluation, evidence.skills()));
        }

        Map<String, Long> skillIdsByPublicId = new HashMap<>();
        bundle.skillsById().values()
                .forEach(skill -> skillIdsByPublicId.put(skill.getPublicId(), skill.getId()));
        Aggregation aggregation = aggregationService.aggregate(contributions,
                bundle.skillsById(), config.doc().skillWeights(), skillIdsByPublicId);

        BigDecimal totalPercent = applyPenalties(aggregation.totalPercent(), penalties);
        Verdict verdict = verdictService.verdict(aggregation.complete(), totalPercent,
                config.doc().thresholds());
        ScoreResultStatus status = aggregation.complete()
                ? ScoreResultStatus.COMPLETED : ScoreResultStatus.MANUAL_REVIEW_REQUIRED;

        ScoringJsonCodec.ConfigSnapshotDoc snapshot = new ScoringJsonCodec.ConfigSnapshotDoc(
                config.versionNo(), aggregation.resolvedWeights(), config.doc().thresholds(),
                defaultPoints, config.doc().rubric());

        LocalDateTime now = LocalDateTime.now(clock);
        ScoreResult result = resultRepository.save(ScoreResult.create(
                UlidCreator.getUlid().toString(), target.orgId(), target.session().getId(),
                target.application().getId(), config.versionNo(), status, verdict,
                aggregation.totalRaw(), aggregation.totalMax(), totalPercent,
                aggregation.evaluatedPercent(), json.write(snapshot),
                penalties.isEmpty() ? null : json.write(penalties), actorId, now));

        persistBreakdown(result, evidences, evaluations, aggregation.skills());

        auditService.recordEntityEvent(successAction, actorId, target.orgId(), "SCORE_RESULT",
                result.getPublicId(), Map.of(
                        "session", target.session().getPublicId(),
                        "status", status.name(),
                        "verdict", verdict.name(),
                        "totalPercent", totalPercent == null ? "" : totalPercent.toPlainString(),
                        "configVersion", config.versionNo()));
        return result;
    }

    /** Applies one explicit rule; unknown types go to manual review. */
    private QuestionEvaluation evaluate(QuestionEvidence evidence, int defaultPoints) {
        int maxPoints = resolvePoints(evidence, defaultPoints);
        EvaluationInput input = new EvaluationInput(evidence.question(), evidence.version(),
                evidence.answer(), evidence.latestTerminalRun(), evidence.manualEvaluation(),
                maxPoints);
        return rules.stream()
                .filter(rule -> rule.supports(evidence.question().getType()))
                .findFirst()
                .map(rule -> rule.evaluate(input))
                .orElseGet(() -> new QuestionEvaluation(
                        QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED, ScoringMethod.NONE,
                        null, new BigDecimal(maxPoints).setScale(ScoreMath.SCALE), null,
                        Map.of("reason", "NO_RULE_FOR_TYPE"), List.of()));
    }

    /** Question point value: explicit grading points or the config default. */
    private int resolvePoints(QuestionEvidence evidence, int defaultPoints) {
        Integer points = questionJson
                .readGradingSpec(evidence.version().getGradingSpecJson()).points();
        return points == null || points < 1 ? defaultPoints : points;
    }

    /** Persists question scores, evidence links and skill scores. */
    private void persistBreakdown(ScoreResult result, List<QuestionEvidence> evidences,
            List<QuestionEvaluation> evaluations, List<SkillAggregate> skillAggregates) {
        for (int index = 0; index < evidences.size(); index++) {
            QuestionEvidence evidence = evidences.get(index);
            QuestionEvaluation evaluation = evaluations.get(index);
            QuestionScore questionScore = questionScoreRepository.save(QuestionScore.create(
                    result.getId(), evidence.step().getId(), evidence.question().getId(),
                    evidence.version().getId(),
                    evidence.answer() == null ? null : evidence.answer().getId(),
                    evaluation.status(), evaluation.method(), evaluation.rawScore(),
                    evaluation.maxScore(), evaluation.percent(),
                    json.write(evaluation.detail())));
            for (QuestionEvaluation.EvidenceRef reference : evaluation.evidence()) {
                evidenceRepository.save(ScoreEvidence.create(result.getId(),
                        questionScore.getId(), reference.type(), reference.answerId(),
                        reference.codeRunId(), reference.manualEvaluationId(),
                        reference.summary()));
            }
        }
        for (SkillAggregate aggregate : skillAggregates) {
            skillScoreRepository.save(SkillScore.create(result.getId(), aggregate.skillId(),
                    aggregate.slug(), aggregate.name(), aggregate.percent(), aggregate.weight(),
                    aggregate.weightedPoints(), aggregate.evaluatedPercent(),
                    aggregate.questionCount()));
        }
    }

    /** Explicit penalties in percent points, clamped at zero (§20). */
    private BigDecimal applyPenalties(BigDecimal totalPercent,
            List<ScoringJsonCodec.PenaltyDoc> penalties) {
        if (totalPercent == null || penalties.isEmpty()) {
            return totalPercent;
        }
        BigDecimal reduced = totalPercent;
        for (ScoringJsonCodec.PenaltyDoc penalty : penalties) {
            reduced = reduced.subtract(penalty.points());
        }
        return reduced.signum() < 0
                ? BigDecimal.ZERO.setScale(ScoreMath.SCALE) : ScoreMath.scaled(reduced);
    }

    private List<ScoringJsonCodec.PenaltyDoc> validatePenalties(
            ScoreDtos.RecalculateRequest request) {
        if (request == null || request.penalties() == null || request.penalties().isEmpty()) {
            return List.of();
        }
        String actorName = currentContext.requireUser().fullName();
        LocalDateTime now = LocalDateTime.now(clock);
        List<ScoringJsonCodec.PenaltyDoc> penalties = new ArrayList<>();
        for (ScoreDtos.PenaltyInput input : request.penalties()) {
            if (input.reason() == null || input.reason().isBlank()
                    || input.reason().length() > MAX_PENALTY_REASON) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                        ErrorCodes.VALIDATION_ERROR,
                        "Every penalty requires a reason (max 300 characters).");
            }
            if (input.points() == null || input.points().signum() <= 0
                    || input.points().compareTo(ScoreMath.HUNDRED) > 0) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                        ErrorCodes.VALIDATION_ERROR,
                        "Penalty points must be between 0 (exclusive) and 100.");
            }
            penalties.add(new ScoringJsonCodec.PenaltyDoc(input.reason().trim(),
                    ScoreMath.scaled(input.points()), actorName, now.toString()));
        }
        return penalties;
    }

    private Verdict parseVerdict(String value) {
        if (value == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    "A verdict is required.");
        }
        try {
            return Verdict.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    "Unknown verdict: " + value);
        }
    }
}
