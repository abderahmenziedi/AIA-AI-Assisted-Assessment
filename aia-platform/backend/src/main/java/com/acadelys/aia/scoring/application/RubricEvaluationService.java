package com.acadelys.aia.scoring.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.scoring.api.dto.ScoreDtos;
import com.acadelys.aia.scoring.application.ApplicationScoreResolver.ScoringTarget;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.CriterionScoreDoc;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.RubricCriterionDoc;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.RubricDoc;
import com.acadelys.aia.scoring.application.rules.ScoreMath;
import com.acadelys.aia.scoring.domain.ManualEvaluation;
import com.acadelys.aia.scoring.infrastructure.ManualEvaluationRepository;
import com.acadelys.aia.session.application.SessionJsonCodec;
import com.acadelys.aia.session.domain.SessionStep;
import com.acadelys.aia.session.infrastructure.SessionStepRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reviewer rubric evaluations (§13/§14/§34): a human scores explicit,
 * versioned criteria for questions the engine cannot evaluate
 * deterministically. SYSTEM_DESIGN uses the job's configured rubric; other
 * manually-reviewable types (QROC, CODE, DEBUG) use a single "correctness"
 * criterion. QCM is never manually reviewable — it is always deterministic.
 *
 * <p>The evaluation is stored SEPARATELY from score results (§25); it only
 * takes effect through the next (re)calculation, and every save is audited
 * with reviewer and timestamp.</p>
 */
@Service
public class RubricEvaluationService {

    /** The single-criterion rubric of non-design manual reviews. */
    public static final RubricDoc CORRECTNESS_RUBRIC = new RubricDoc(List.of(
            new RubricCriterionDoc("correctness", "Correctness",
                    "How correct and complete is the candidate's answer?",
                    10, BigDecimal.ONE)));

    private static final int MAX_NOTE = 1000;
    private static final int MAX_OVERALL_NOTE = 4000;

    private final ApplicationScoreResolver resolver;
    private final ScoringConfigService configService;
    private final QuestionRepository questionRepository;
    private final SessionStepRepository stepRepository;
    private final ManualEvaluationRepository evaluationRepository;
    private final SessionJsonCodec sessionJson;
    private final ScoringJsonCodec json;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public RubricEvaluationService(ApplicationScoreResolver resolver,
            ScoringConfigService configService, QuestionRepository questionRepository,
            SessionStepRepository stepRepository, ManualEvaluationRepository evaluationRepository,
            SessionJsonCodec sessionJson, ScoringJsonCodec json, AuditService auditService,
            CurrentContext currentContext, Clock clock) {
        this.resolver = resolver;
        this.configService = configService;
        this.questionRepository = questionRepository;
        this.stepRepository = stepRepository;
        this.evaluationRepository = evaluationRepository;
        this.sessionJson = sessionJson;
        this.json = json;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /** The rubric a question type is reviewed against. */
    public RubricDoc rubricFor(QuestionType type, RubricDoc configuredRubric) {
        return type == QuestionType.SYSTEM_DESIGN ? configuredRubric : CORRECTNESS_RUBRIC;
    }

    /** Saves (or replaces) the reviewer evaluation of one question. */
    @Transactional
    public ManualEvaluation submit(String applicationPublicId, String questionPublicId,
            ScoreDtos.ManualEvaluationRequest request) {
        ScoringTarget target = resolver.resolveScorable(applicationPublicId);
        Question question = requireQuestionInSession(target, questionPublicId);
        if (question.getType() == QuestionType.QCM) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.QUESTION_NOT_REVIEWABLE,
                    "QCM questions are always evaluated deterministically.");
        }

        RubricDoc rubric = rubricFor(question.getType(),
                configService.latest(target.application().getJobId()).doc().rubric());
        List<CriterionScoreDoc> scored = validate(request, rubric);
        Totals totals = totalsOf(scored);

        Long reviewerId = currentContext.requireUser().id();
        LocalDateTime now = LocalDateTime.now(clock);
        Long versionId = frozenVersionId(target, question.getId());
        String overallNote = request.overallNote() == null || request.overallNote().isBlank()
                ? null : request.overallNote().trim();

        ManualEvaluation evaluation = evaluationRepository
                .findBySessionIdAndQuestionId(target.session().getId(), question.getId())
                .map(existing -> {
                    existing.update(json.write(scored), totals.raw(), totals.max(),
                            totals.percent(), overallNote, reviewerId, now);
                    return evaluationRepository.save(existing);
                })
                .orElseGet(() -> evaluationRepository.save(ManualEvaluation.create(
                        UlidCreator.getUlid().toString(), target.orgId(),
                        target.session().getId(), question.getId(), versionId,
                        json.write(scored), totals.raw(), totals.max(), totals.percent(),
                        overallNote, reviewerId, now)));

        auditService.recordEntityEvent(AuditActions.MANUAL_RUBRIC_SCORED, reviewerId,
                target.orgId(), "MANUAL_EVALUATION", evaluation.getPublicId(), Map.of(
                        "question", questionPublicId,
                        "session", target.session().getPublicId(),
                        "percent", totals.percent().toPlainString(),
                        "criteria", scored.size()));
        return evaluation;
    }

    // ------------------------------------------------------------------
    // Validation & math
    // ------------------------------------------------------------------

    private record Totals(BigDecimal raw, BigDecimal max, BigDecimal percent) {
    }

    /** Weighted rubric aggregate: Σ(wᵢ × scoreᵢ/maxᵢ) / Σwᵢ × 100. */
    private Totals totalsOf(List<CriterionScoreDoc> scored) {
        BigDecimal raw = BigDecimal.ZERO;
        BigDecimal max = BigDecimal.ZERO;
        BigDecimal weightedSum = BigDecimal.ZERO;
        BigDecimal weightSum = BigDecimal.ZERO;
        for (CriterionScoreDoc criterion : scored) {
            raw = raw.add(BigDecimal.valueOf(criterion.score()));
            max = max.add(BigDecimal.valueOf(criterion.maxScore()));
            weightedSum = weightedSum.add(criterion.weight().multiply(
                    ScoreMath.fraction(BigDecimal.valueOf(criterion.score()),
                            BigDecimal.valueOf(criterion.maxScore()))));
            weightSum = weightSum.add(criterion.weight());
        }
        BigDecimal percent = ScoreMath.percentOf(ScoreMath.fraction(weightedSum, weightSum));
        return new Totals(raw.setScale(ScoreMath.SCALE, RoundingMode.HALF_UP),
                max.setScale(ScoreMath.SCALE, RoundingMode.HALF_UP), percent);
    }

    /** Submitted criteria must exactly cover the expected rubric. */
    private List<CriterionScoreDoc> validate(ScoreDtos.ManualEvaluationRequest request,
            RubricDoc rubric) {
        if (request == null || request.criteria() == null || request.criteria().isEmpty()) {
            throw invalid("At least one rubric criterion score is required.");
        }
        if (request.overallNote() != null && request.overallNote().length() > MAX_OVERALL_NOTE) {
            throw invalid("The overall note exceeds " + MAX_OVERALL_NOTE + " characters.");
        }
        Map<String, RubricCriterionDoc> expected = new LinkedHashMap<>();
        rubric.criteria().forEach(criterion -> expected.put(criterion.id(), criterion));

        Map<String, ScoreDtos.CriterionScoreInput> submitted = new LinkedHashMap<>();
        for (ScoreDtos.CriterionScoreInput input : request.criteria()) {
            if (input.id() == null || submitted.put(input.id(), input) != null) {
                throw invalid("Duplicate or missing criterion id in the submission.");
            }
        }
        if (!submitted.keySet().equals(expected.keySet())) {
            throw invalid("The submission must score every rubric criterion exactly once.");
        }

        List<CriterionScoreDoc> scored = new ArrayList<>();
        for (RubricCriterionDoc criterion : expected.values()) {
            ScoreDtos.CriterionScoreInput input = submitted.get(criterion.id());
            if (input.score() == null || input.score() < 0
                    || input.score() > criterion.maxScore()) {
                throw invalid("Criterion '" + criterion.label() + "' requires a score between 0 "
                        + "and " + criterion.maxScore() + ".");
            }
            if (input.note() != null && input.note().length() > MAX_NOTE) {
                throw invalid("A criterion note exceeds " + MAX_NOTE + " characters.");
            }
            scored.add(new CriterionScoreDoc(criterion.id(), criterion.label(), input.score(),
                    criterion.maxScore(), criterion.weight(),
                    input.note() == null || input.note().isBlank() ? null : input.note().trim()));
        }
        return scored;
    }

    /** The question must belong to the session's frozen selection. */
    private Question requireQuestionInSession(ScoringTarget target, String questionPublicId) {
        Question question = questionRepository
                .findByPublicIdAndOrgId(questionPublicId, target.orgId())
                .orElseThrow(this::questionNotFound);
        List<SessionStep> steps = stepRepository
                .findBySessionIdOrderByStepOrderAsc(target.session().getId());
        boolean inSession = steps.stream()
                .flatMap(step -> sessionJson.readRefs(step.getQuestionRefsJson()).stream())
                .anyMatch(ref -> ref.questionId().equals(question.getId()));
        if (!inSession) {
            throw questionNotFound();
        }
        return question;
    }

    /** The pinned version id of one question inside the frozen refs. */
    private Long frozenVersionId(ScoringTarget target, Long questionId) {
        return stepRepository.findBySessionIdOrderByStepOrderAsc(target.session().getId()).stream()
                .flatMap(step -> sessionJson.readRefs(step.getQuestionRefsJson()).stream())
                .filter(ref -> ref.questionId().equals(questionId))
                .map(ref -> ref.questionVersionId())
                .findFirst()
                .orElseThrow(this::questionNotFound);
    }

    private ApiException questionNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                "The question does not belong to this assessment.");
    }

    private ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.RUBRIC_INVALID,
                message);
    }
}
