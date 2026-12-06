package com.acadelys.aia.scoring.application;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.port.UserDirectory;
import com.acadelys.aia.execution.domain.CodeRun;
import com.acadelys.aia.execution.infrastructure.CodeRunRepository;
import com.acadelys.aia.question.application.QuestionJsonCodec;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionSkill;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionSkillRepository;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.question.infrastructure.SkillRepository;
import com.acadelys.aia.scoring.api.dto.ScoreDtos;
import com.acadelys.aia.scoring.application.ApplicationScoreResolver.ScoringTarget;
import com.acadelys.aia.scoring.application.ScoringJsonCodec.ConfigSnapshotDoc;
import com.acadelys.aia.scoring.domain.ManualEvaluation;
import com.acadelys.aia.scoring.domain.QuestionScore;
import com.acadelys.aia.scoring.domain.ScoreEvidence;
import com.acadelys.aia.scoring.domain.ScoreOverride;
import com.acadelys.aia.scoring.domain.ScoreResult;
import com.acadelys.aia.scoring.domain.ScoreResultStatus;
import com.acadelys.aia.scoring.domain.SkillScore;
import com.acadelys.aia.scoring.infrastructure.ManualEvaluationRepository;
import com.acadelys.aia.scoring.infrastructure.QuestionScoreRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreEvidenceRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreOverrideRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreResultRepository;
import com.acadelys.aia.scoring.infrastructure.SkillScoreRepository;
import com.acadelys.aia.session.application.SessionJsonCodec;
import com.acadelys.aia.session.domain.Answer;
import com.acadelys.aia.session.domain.SessionStep;
import com.acadelys.aia.session.infrastructure.AnswerRepository;
import com.acadelys.aia.session.infrastructure.SessionStepRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-side assembly of the recruiter score views and the candidate-safe
 * result. Everything is bulk-loaded (§46) — one query per table, never per
 * question. Candidate responses are built from a dedicated code path that
 * only ever touches aggregate numbers (§31).
 */
@Component
public class ScoreViewAssembler {

    private final ScoreResultRepository resultRepository;
    private final QuestionScoreRepository questionScoreRepository;
    private final SkillScoreRepository skillScoreRepository;
    private final ScoreEvidenceRepository evidenceRepository;
    private final ScoreOverrideRepository overrideRepository;
    private final ManualEvaluationRepository manualEvaluationRepository;
    private final QuestionRepository questionRepository;
    private final QuestionVersionRepository versionRepository;
    private final QuestionSkillRepository questionSkillRepository;
    private final SkillRepository skillRepository;
    private final SessionStepRepository stepRepository;
    private final AnswerRepository answerRepository;
    private final CodeRunRepository codeRunRepository;
    private final UserDirectory userDirectory;
    private final QuestionJsonCodec questionJson;
    private final SessionJsonCodec sessionJson;
    private final ScoringJsonCodec json;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public ScoreViewAssembler(ScoreResultRepository resultRepository,
            QuestionScoreRepository questionScoreRepository,
            SkillScoreRepository skillScoreRepository, ScoreEvidenceRepository evidenceRepository,
            ScoreOverrideRepository overrideRepository,
            ManualEvaluationRepository manualEvaluationRepository,
            QuestionRepository questionRepository, QuestionVersionRepository versionRepository,
            QuestionSkillRepository questionSkillRepository, SkillRepository skillRepository,
            SessionStepRepository stepRepository, AnswerRepository answerRepository,
            CodeRunRepository codeRunRepository, UserDirectory userDirectory,
            QuestionJsonCodec questionJson, SessionJsonCodec sessionJson, ScoringJsonCodec json) {
        this.resultRepository = resultRepository;
        this.questionScoreRepository = questionScoreRepository;
        this.skillScoreRepository = skillScoreRepository;
        this.evidenceRepository = evidenceRepository;
        this.overrideRepository = overrideRepository;
        this.manualEvaluationRepository = manualEvaluationRepository;
        this.questionRepository = questionRepository;
        this.versionRepository = versionRepository;
        this.questionSkillRepository = questionSkillRepository;
        this.skillRepository = skillRepository;
        this.stepRepository = stepRepository;
        this.answerRepository = answerRepository;
        this.codeRunRepository = codeRunRepository;
        this.userDirectory = userDirectory;
        this.questionJson = questionJson;
        this.sessionJson = sessionJson;
        this.json = json;
    }

    // ------------------------------------------------------------------
    // Score view
    // ------------------------------------------------------------------

    /** The application's current score state (NOT_STARTED shell when none). */
    @Transactional(readOnly = true)
    public ScoreDtos.ScoreView scoreView(ScoringTarget target) {
        List<ScoreResult> history =
                resultRepository.findBySessionIdOrderByIdDesc(target.session().getId());
        if (history.isEmpty()) {
            return new ScoreDtos.ScoreView("NOT_STARTED", null,
                    target.session().getStatus().name(), null, null, null, null, null,
                    List.of(), List.of(), List.of(), List.of(), null);
        }
        ScoreResult current = history.get(0);
        ConfigSnapshotDoc snapshot = json.readSnapshot(current.getConfigSnapshotJson());

        List<QuestionScore> questionScores =
                questionScoreRepository.findByScoreResultIdOrderByIdAsc(current.getId());
        List<SkillScore> skillScores =
                skillScoreRepository.findByScoreResultIdOrderByIdAsc(current.getId());
        List<ScoreEvidence> evidence =
                evidenceRepository.findByScoreResultIdOrderByIdAsc(current.getId());
        Map<Long, Long> evidenceCounts = evidence.stream()
                .collect(Collectors.groupingBy(ScoreEvidence::getQuestionScoreId,
                        Collectors.counting()));

        Joined joined = join(questionScores);
        ScoreOverride override =
                overrideRepository.findByScoreResultId(current.getId()).orElse(null);
        Map<Long, UserDirectory.UserView> users = usersOf(override == null
                ? List.of() : List.of(override.getActorUserId()));

        List<ScoreDtos.QuestionScoreView> questions = questionScores.stream()
                .map(score -> toQuestionView(score, joined,
                        evidenceCounts.getOrDefault(score.getId(), 0L).intValue()))
                .filter(Objects::nonNull)
                .toList();

        return new ScoreDtos.ScoreView(
                current.getStatus().name(),
                current.getPublicId(),
                target.session().getStatus().name(),
                current.getScoringConfigVersion(),
                current.getVerdict() == null ? null : current.getVerdict().name(),
                override == null ? null : new ScoreDtos.OverrideView(
                        override.getNewVerdict().name(), override.getOriginalVerdict().name(),
                        override.getReason(), nameOf(users, override.getActorUserId()),
                        override.getCreatedAt()),
                new ScoreDtos.TotalsView(current.getTotalRaw(), current.getTotalMax(),
                        current.getTotalPercent(), current.getEvaluatedPercent()),
                new ScoreDtos.ThresholdsView(snapshot.thresholds().hire(),
                        snapshot.thresholds().maybe()),
                json.readPenalties(current.getPenaltiesJson()).stream()
                        .map(penalty -> new ScoreDtos.PenaltyView(penalty.reason(),
                                penalty.points(), penalty.actorName(), penalty.at()))
                        .toList(),
                skillScores.stream()
                        .map(skill -> new ScoreDtos.SkillView(
                                skillPublicId(skill), skill.getSkillSlug(), skill.getSkillName(),
                                skill.getPercent(), skill.getWeight(), skill.getWeightedPoints(),
                                skill.getEvaluatedPercent(), skill.getQuestionCount()))
                        .toList(),
                questions,
                history.stream()
                        .map(result -> new ScoreDtos.HistoryEntry(result.getPublicId(),
                                result.getScoringConfigVersion(), result.getStatus().name(),
                                result.getVerdict() == null ? null : result.getVerdict().name(),
                                result.getTotalPercent(), result.getCreatedAt(),
                                result.getId().equals(current.getId())))
                        .toList(),
                current.getCreatedAt());
    }

    // ------------------------------------------------------------------
    // Evidence drill-down
    // ------------------------------------------------------------------

    /** Full evidence behind the CURRENT result — 404 when none exists. */
    @Transactional(readOnly = true)
    public ScoreDtos.EvidenceView evidenceView(ScoringTarget target) {
        ScoreResult current = resultRepository
                .findFirstBySessionIdOrderByIdDesc(target.session().getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.SCORE_NOT_FOUND,
                        "No score has been calculated for this application yet."));
        ConfigSnapshotDoc snapshot = json.readSnapshot(current.getConfigSnapshotJson());

        List<QuestionScore> questionScores =
                questionScoreRepository.findByScoreResultIdOrderByIdAsc(current.getId());
        Joined joined = join(questionScores);

        Map<Long, List<ScoreEvidence>> evidenceByScore = evidenceRepository
                .findByScoreResultIdOrderByIdAsc(current.getId()).stream()
                .collect(Collectors.groupingBy(ScoreEvidence::getQuestionScoreId));
        Map<Long, Answer> answers = answerRepository.findAllById(questionScores.stream()
                        .map(QuestionScore::getAnswerId).filter(Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(Answer::getId, Function.identity()));
        Map<Long, CodeRun> runs = codeRunRepository.findAllById(evidenceByScore.values().stream()
                        .flatMap(List::stream).map(ScoreEvidence::getCodeRunId)
                        .filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(CodeRun::getId, Function.identity()));
        Map<Long, ManualEvaluation> manualByQuestion = manualEvaluationRepository
                .findBySessionId(target.session().getId()).stream()
                .collect(Collectors.toMap(ManualEvaluation::getQuestionId, Function.identity()));
        Map<Long, UserDirectory.UserView> users = usersOf(manualByQuestion.values().stream()
                .map(ManualEvaluation::getReviewerUserId).distinct().toList());

        List<ScoreDtos.QuestionEvidenceView> questions = new ArrayList<>();
        for (QuestionScore score : questionScores) {
            Question question = joined.questions().get(score.getQuestionId());
            QuestionVersion version = joined.versions().get(score.getQuestionVersionId());
            SessionStep step = joined.steps().get(score.getSessionStepId());
            if (question == null || version == null || step == null) {
                continue;
            }
            QuestionType type = question.getType();
            Answer answer = score.getAnswerId() == null ? null : answers.get(score.getAnswerId());

            List<ScoreDtos.QcmOptionView> options = null;
            if (type == QuestionType.QCM) {
                options = questionJson.readQcmOptions(version.getOptionsJson()).options().stream()
                        .map(option -> new ScoreDtos.QcmOptionView(option.id(), option.text()))
                        .toList();
            }

            boolean reviewable = type != QuestionType.QCM;
            List<ScoreDtos.RubricCriterionView> rubric = null;
            if (reviewable) {
                ScoringJsonCodec.RubricDoc doc = type == QuestionType.SYSTEM_DESIGN
                        ? snapshot.rubric() : RubricEvaluationService.CORRECTNESS_RUBRIC;
                rubric = doc.criteria().stream()
                        .map(criterion -> new ScoreDtos.RubricCriterionView(criterion.id(),
                                criterion.label(), criterion.description(), criterion.maxScore(),
                                criterion.weight()))
                        .toList();
            }

            ManualEvaluation manual = manualByQuestion.get(score.getQuestionId());
            questions.add(new ScoreDtos.QuestionEvidenceView(
                    question.getPublicId(), version.getVersionNo(), step.getStepOrder(),
                    step.getTitle(), version.getTitle(), version.getStatement(), type.name(),
                    version.getDifficulty(), score.getEvaluationStatus().name(),
                    score.getMethod() == null ? null : score.getMethod().name(),
                    score.getRawScore(), score.getMaxScore(), score.getPercent(),
                    json.readDetail(score.getDetailJson()), options,
                    answer == null ? null : new ScoreDtos.AnswerEvidence(
                            sessionJson.readPayload(answer.getPayloadJson()),
                            answer.getUpdatedAt() == null
                                    ? answer.getCreatedAt() : answer.getUpdatedAt(),
                            answer.getSubmittedAt()),
                    evidenceByScore.getOrDefault(score.getId(), List.of()).stream()
                            .map(item -> toEvidenceItem(item, runs))
                            .toList(),
                    reviewable, rubric,
                    manual == null ? null : toRubricView(manual, users)));
        }
        return new ScoreDtos.EvidenceView(current.getPublicId(), questions);
    }

    /** Public view of one saved rubric evaluation. */
    public ScoreDtos.RubricEvaluationView toRubricView(ManualEvaluation manual,
            Map<Long, UserDirectory.UserView> users) {
        return new ScoreDtos.RubricEvaluationView(
                manual.getPublicId(),
                json.readCriterionScores(manual.getRubricJson()).stream()
                        .map(criterion -> new ScoreDtos.CriterionScoreView(criterion.id(),
                                criterion.label(), criterion.score(), criterion.maxScore(),
                                criterion.weight(), criterion.note()))
                        .toList(),
                manual.getRawScore(), manual.getMaxScore(), manual.getPercent(),
                manual.getOverallNote(), nameOf(users, manual.getReviewerUserId()),
                manual.getUpdatedAt() == null ? manual.getCreatedAt() : manual.getUpdatedAt());
    }

    /** Rubric view with reviewer name resolution (single evaluation). */
    public ScoreDtos.RubricEvaluationView toRubricView(ManualEvaluation manual) {
        return toRubricView(manual, usersOf(List.of(manual.getReviewerUserId())));
    }

    // ------------------------------------------------------------------
    // Candidate-safe result
    // ------------------------------------------------------------------

    /**
     * What the candidate may see: PENDING until a COMPLETED calculation
     * exists, then aggregate percentages only. No verdicts, no thresholds,
     * no per-question detail, no reviewer material — ever.
     */
    @Transactional(readOnly = true)
    public ScoreDtos.CandidateResultResponse candidateResult(Long sessionId) {
        ScoreResult current =
                resultRepository.findFirstBySessionIdOrderByIdDesc(sessionId).orElse(null);
        if (current == null || current.getStatus() != ScoreResultStatus.COMPLETED) {
            return new ScoreDtos.CandidateResultResponse("PENDING", null, null);
        }
        List<ScoreDtos.CandidateSkillResult> skills = skillScoreRepository
                .findByScoreResultIdOrderByIdAsc(current.getId()).stream()
                .filter(skill -> skill.getPercent() != null)
                .map(skill -> new ScoreDtos.CandidateSkillResult(skill.getSkillName(),
                        skill.getPercent()))
                .toList();
        return new ScoreDtos.CandidateResultResponse("AVAILABLE", current.getTotalPercent(),
                skills);
    }

    // ------------------------------------------------------------------
    // Shared joins
    // ------------------------------------------------------------------

    /** Bulk-joined reference data of one result's question scores. */
    private record Joined(Map<Long, Question> questions, Map<Long, QuestionVersion> versions,
            Map<Long, SessionStep> steps, Map<Long, List<QuestionSkill>> skillLinks,
            Map<Long, Skill> skills) {
    }

    private Joined join(List<QuestionScore> questionScores) {
        List<Long> versionIds = questionScores.stream()
                .map(QuestionScore::getQuestionVersionId).distinct().toList();
        Map<Long, Question> questions = questionRepository.findAllById(questionScores.stream()
                        .map(QuestionScore::getQuestionId).distinct().toList())
                .stream().collect(Collectors.toMap(Question::getId, Function.identity()));
        Map<Long, QuestionVersion> versions = versionRepository.findAllById(versionIds).stream()
                .collect(Collectors.toMap(QuestionVersion::getId, Function.identity()));
        Map<Long, SessionStep> steps = stepRepository.findAllById(questionScores.stream()
                        .map(QuestionScore::getSessionStepId).distinct().toList())
                .stream().collect(Collectors.toMap(SessionStep::getId, Function.identity()));
        Map<Long, List<QuestionSkill>> skillLinks = questionSkillRepository
                .findByQuestionVersionIdIn(versionIds).stream()
                .collect(Collectors.groupingBy(QuestionSkill::getQuestionVersionId));
        Map<Long, Skill> skills = skillRepository.findAllById(skillLinks.values().stream()
                        .flatMap(List::stream).map(QuestionSkill::getSkillId).distinct().toList())
                .stream().collect(Collectors.toMap(Skill::getId, Function.identity()));
        return new Joined(questions, versions, steps, skillLinks, skills);
    }

    private ScoreDtos.QuestionScoreView toQuestionView(QuestionScore score, Joined joined,
            int evidenceCount) {
        Question question = joined.questions().get(score.getQuestionId());
        QuestionVersion version = joined.versions().get(score.getQuestionVersionId());
        SessionStep step = joined.steps().get(score.getSessionStepId());
        if (question == null || version == null || step == null) {
            return null;
        }
        List<String> skillNames = joined.skillLinks()
                .getOrDefault(version.getId(), List.of()).stream()
                .map(link -> joined.skills().get(link.getSkillId()))
                .filter(Objects::nonNull)
                .map(Skill::getName)
                .sorted()
                .toList();
        return new ScoreDtos.QuestionScoreView(question.getPublicId(), version.getVersionNo(),
                step.getStepOrder(), step.getTitle(), version.getTitle(),
                question.getType().name(), version.getDifficulty(),
                score.getEvaluationStatus().name(),
                score.getMethod() == null ? null : score.getMethod().name(),
                score.getRawScore(), score.getMaxScore(), score.getPercent(), skillNames,
                evidenceCount);
    }

    private ScoreDtos.EvidenceItem toEvidenceItem(ScoreEvidence item, Map<Long, CodeRun> runs) {
        ScoreDtos.CodeRunEvidence runView = null;
        if (item.getCodeRunId() != null) {
            CodeRun run = runs.get(item.getCodeRunId());
            if (run != null) {
                Integer passed = null;
                Integer total = null;
                Map<String, Object> tests = json.readDetail(run.getTestResultJson());
                if (tests.get("passed") instanceof Number number) {
                    passed = number.intValue();
                }
                if (tests.get("total") instanceof Number number) {
                    total = number.intValue();
                }
                runView = new ScoreDtos.CodeRunEvidence(run.getPublicId(),
                        run.getStatus().name(), run.getExitClass(), passed, total,
                        run.getDurationMs(), run.getLanguage(), run.getCompletedAt());
            }
        }
        return new ScoreDtos.EvidenceItem(item.getEvidenceType().name(), item.getSummary(),
                runView);
    }

    private String skillPublicId(SkillScore skill) {
        if (skill.getSkillId() == null) {
            return null;
        }
        return skillRepository.findById(skill.getSkillId())
                .map(Skill::getPublicId).orElse(null);
    }

    private Map<Long, UserDirectory.UserView> usersOf(Collection<Long> userIds) {
        return userDirectory.usersByIds(userIds);
    }

    private String nameOf(Map<Long, UserDirectory.UserView> users, Long userId) {
        UserDirectory.UserView user = users.get(userId);
        return user == null ? null : user.fullName();
    }
}
