package com.acadelys.aia.scoring.application;

import com.acadelys.aia.execution.domain.CodeRun;
import com.acadelys.aia.execution.infrastructure.CodeRunRepository;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionSkill;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionSkillRepository;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.question.infrastructure.SkillRepository;
import com.acadelys.aia.scoring.domain.ManualEvaluation;
import com.acadelys.aia.scoring.infrastructure.ManualEvaluationRepository;
import com.acadelys.aia.session.application.SessionJsonCodec;
import com.acadelys.aia.session.application.SessionJsonCodec.QuestionRefDoc;
import com.acadelys.aia.session.domain.Answer;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.domain.SessionStep;
import com.acadelys.aia.session.infrastructure.AnswerRepository;
import com.acadelys.aia.session.infrastructure.SessionStepRepository;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Bulk-loads the complete immutable evidence of one session for a
 * calculation (§22, §46): frozen question refs, pinned versions, frozen
 * answers, terminal code runs, manual evaluations and skill links — one
 * query per table, never per question. The result is a self-contained
 * in-memory bundle; the calculation itself touches no repository.
 */
@Component
public class ScoringEvidenceLoader {

    /** One question of the session with everything a rule may look at. */
    public record QuestionEvidence(SessionStep step, int orderIdx, Question question,
            QuestionVersion version, Answer answer, CodeRun latestTerminalRun,
            ManualEvaluation manualEvaluation, List<QuestionSkill> skills) {

        public QuestionEvidence {
            skills = List.copyOf(skills);
        }
    }

    /** The full evidence bundle of one session. */
    public record EvidenceBundle(AssessmentSession session, List<SessionStep> steps,
            List<QuestionEvidence> questions, Map<Long, Skill> skillsById) {

        public EvidenceBundle {
            steps = List.copyOf(steps);
            questions = List.copyOf(questions);
            skillsById = Map.copyOf(skillsById);
        }
    }

    private final SessionStepRepository stepRepository;
    private final AnswerRepository answerRepository;
    private final CodeRunRepository codeRunRepository;
    private final ManualEvaluationRepository manualEvaluationRepository;
    private final QuestionRepository questionRepository;
    private final QuestionVersionRepository versionRepository;
    private final QuestionSkillRepository questionSkillRepository;
    private final SkillRepository skillRepository;
    private final SessionJsonCodec sessionJson;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public ScoringEvidenceLoader(SessionStepRepository stepRepository,
            AnswerRepository answerRepository, CodeRunRepository codeRunRepository,
            ManualEvaluationRepository manualEvaluationRepository,
            QuestionRepository questionRepository, QuestionVersionRepository versionRepository,
            QuestionSkillRepository questionSkillRepository, SkillRepository skillRepository,
            SessionJsonCodec sessionJson) {
        this.stepRepository = stepRepository;
        this.answerRepository = answerRepository;
        this.codeRunRepository = codeRunRepository;
        this.manualEvaluationRepository = manualEvaluationRepository;
        this.questionRepository = questionRepository;
        this.versionRepository = versionRepository;
        this.questionSkillRepository = questionSkillRepository;
        this.skillRepository = skillRepository;
        this.sessionJson = sessionJson;
    }

    /** Loads everything the calculation needs in a fixed number of queries. */
    public EvidenceBundle load(AssessmentSession session) {
        List<SessionStep> steps =
                stepRepository.findBySessionIdOrderByStepOrderAsc(session.getId());

        record StepRef(SessionStep step, QuestionRefDoc ref) {
        }
        List<StepRef> refs = steps.stream()
                .flatMap(step -> sessionJson.readRefs(step.getQuestionRefsJson()).stream()
                        .sorted(Comparator.comparingInt(QuestionRefDoc::orderIdx))
                        .map(ref -> new StepRef(step, ref)))
                .toList();

        List<Long> questionIds = refs.stream()
                .map(entry -> entry.ref().questionId()).distinct().toList();
        List<Long> versionIds = refs.stream()
                .map(entry -> entry.ref().questionVersionId()).distinct().toList();

        Map<Long, Question> questions = questionRepository.findAllById(questionIds).stream()
                .collect(Collectors.toMap(Question::getId, Function.identity()));
        Map<Long, QuestionVersion> versions = versionRepository.findAllById(versionIds).stream()
                .collect(Collectors.toMap(QuestionVersion::getId, Function.identity()));
        Map<Long, List<QuestionSkill>> skillLinks = questionSkillRepository
                .findByQuestionVersionIdIn(versionIds).stream()
                .collect(Collectors.groupingBy(QuestionSkill::getQuestionVersionId));

        Map<Long, Skill> skills = skillRepository.findAllById(skillLinks.values().stream()
                        .flatMap(List::stream).map(QuestionSkill::getSkillId).distinct().toList())
                .stream().collect(Collectors.toMap(Skill::getId, Function.identity()));

        // One answer row per (step, question); indexed for direct lookup.
        Map<String, Answer> answers = answerRepository
                .findBySessionStepIdIn(steps.stream().map(SessionStep::getId).toList()).stream()
                .collect(Collectors.toMap(
                        answer -> answer.getSessionStepId() + ":" + answer.getQuestionId(),
                        Function.identity()));

        // Latest TERMINAL run per (step, question): rows are scanned oldest
        // first, so the surviving map value is deterministic.
        Map<String, CodeRun> latestRuns = new HashMap<>();
        for (CodeRun run : codeRunRepository.findBySessionIdOrderByIdAsc(session.getId())) {
            if (run.getStatus().isTerminal()) {
                latestRuns.put(run.getSessionStepId() + ":" + run.getQuestionId(), run);
            }
        }

        Map<Long, ManualEvaluation> manualByQuestion = manualEvaluationRepository
                .findBySessionId(session.getId()).stream()
                .collect(Collectors.toMap(ManualEvaluation::getQuestionId, Function.identity()));

        List<QuestionEvidence> evidence = refs.stream()
                .map(entry -> {
                    Question question = questions.get(entry.ref().questionId());
                    QuestionVersion version = versions.get(entry.ref().questionVersionId());
                    if (question == null || version == null) {
                        return null;
                    }
                    String key = entry.step().getId() + ":" + question.getId();
                    return new QuestionEvidence(entry.step(), entry.ref().orderIdx(), question,
                            version, answers.get(key), latestRuns.get(key),
                            manualByQuestion.get(question.getId()),
                            skillLinks.getOrDefault(version.getId(), List.of()));
                })
                .filter(Objects::nonNull)
                .toList();

        return new EvidenceBundle(session, steps, evidence, skills);
    }
}
