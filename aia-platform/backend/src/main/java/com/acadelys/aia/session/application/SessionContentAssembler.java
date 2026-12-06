package com.acadelys.aia.session.application;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.question.application.QuestionJsonCodec;
import com.acadelys.aia.question.domain.CodeTask;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.infrastructure.CodeTaskRepository;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.AnswerView;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.CodeTaskView;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.DesignBrief;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.QcmOptionView;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.QcmView;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.QuestionView;
import com.acadelys.aia.session.application.SessionJsonCodec.QuestionRefDoc;
import com.acadelys.aia.session.domain.Answer;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Builds the candidate-safe question views for a running step and
 * validates incoming answer payloads against the pinned question version.
 *
 * <p>SAFETY CONTRACT: nothing produced here may ever contain
 * {@code answer_key_json}, grading points, test bundle references, hidden
 * test flags or internal ids. The recruiter DTOs of the question module
 * are deliberately NOT reused (they include answer keys).</p>
 */
@Component
public class SessionContentAssembler {

    /** One resolved question: head + pinned version + code material. */
    public record ResolvedQuestion(Question question, QuestionVersion version,
            List<CodeTask> codeTasks) {

        public ResolvedQuestion {
            codeTasks = List.copyOf(codeTasks);
        }
    }

    /**
     * The server-trusted execution spec of one code task: the object-storage
     * test bundle, the resolved runner limits and the hidden-test flag. This
     * is backend-only material — it is handed to the execution orchestrator,
     * never to the candidate view.
     */
    public record CodeExecutionSpec(String language, String testBundleRef, boolean hiddenTests,
            Integer timeLimitSec, Integer memoryLimitMb) {
    }

    private static final int MAX_TEXT_CHARS = 20_000;
    private static final int MAX_DESIGN_CHARS = 50_000;
    private static final int MAX_CODE_CHARS = 100_000;

    private final QuestionRepository questionRepository;
    private final QuestionVersionRepository versionRepository;
    private final CodeTaskRepository codeTaskRepository;
    private final QuestionJsonCodec questionJson;
    private final SessionJsonCodec sessionJson;

    public SessionContentAssembler(QuestionRepository questionRepository,
            QuestionVersionRepository versionRepository, CodeTaskRepository codeTaskRepository,
            QuestionJsonCodec questionJson, SessionJsonCodec sessionJson) {
        this.questionRepository = questionRepository;
        this.versionRepository = versionRepository;
        this.codeTaskRepository = codeTaskRepository;
        this.questionJson = questionJson;
        this.sessionJson = sessionJson;
    }

    /** Batch-resolves the frozen refs of one step (no N+1). */
    public Map<Long, ResolvedQuestion> resolve(List<QuestionRefDoc> refs) {
        if (refs.isEmpty()) {
            return Map.of();
        }
        Map<Long, Question> questions = questionRepository.findAllById(
                refs.stream().map(QuestionRefDoc::questionId).distinct().toList())
                .stream().collect(Collectors.toMap(Question::getId, Function.identity()));
        Map<Long, QuestionVersion> versions = versionRepository.findAllById(
                refs.stream().map(QuestionRefDoc::questionVersionId).distinct().toList())
                .stream().collect(Collectors.toMap(QuestionVersion::getId, Function.identity()));
        Map<Long, List<CodeTask>> tasksByVersion = codeTaskRepository
                .findByQuestionVersionIdIn(List.copyOf(versions.keySet())).stream()
                .collect(Collectors.groupingBy(CodeTask::getQuestionVersionId));

        return refs.stream()
                .filter(ref -> questions.containsKey(ref.questionId())
                        && versions.containsKey(ref.questionVersionId()))
                .collect(Collectors.toMap(QuestionRefDoc::questionId, ref -> new ResolvedQuestion(
                        questions.get(ref.questionId()),
                        versions.get(ref.questionVersionId()),
                        tasksByVersion.getOrDefault(ref.questionVersionId(), List.of()))));
    }

    /**
     * Execution spec of the pinned code task for the chosen language. 422
     * when the language is not offered by this question version.
     */
    public CodeExecutionSpec resolveCodeSpec(ResolvedQuestion resolved, String language) {
        CodeTask task = resolved.codeTasks().stream()
                .filter(candidate -> candidate.getLanguage().name().equals(language))
                .findFirst()
                .orElseThrow(() -> invalid("The language is not available for this question."));
        QuestionJsonCodec.CodeLimitsDoc limits =
                questionJson.readCodeLimits(task.getLimitsJson());
        QuestionJsonCodec.TestVisibilityDoc visibility =
                questionJson.readTestVisibility(task.getTestVisibilityJson());
        return new CodeExecutionSpec(task.getLanguage().name(), task.getTestBundleRef(),
                visibility.hidden(), limits.timeLimitSec(), limits.memoryLimitMb());
    }

    /** Candidate-safe view of one pinned question with its saved answer. */
    public QuestionView toView(ResolvedQuestion resolved, Answer answer) {
        Question question = resolved.question();
        QuestionVersion version = resolved.version();
        QuestionType type = question.getType();

        QcmView qcm = null;
        if (type == QuestionType.QCM) {
            QuestionJsonCodec.QcmOptionsDoc options =
                    questionJson.readQcmOptions(version.getOptionsJson());
            qcm = new QcmView(options.mode().name(), options.options().stream()
                    .map(option -> new QcmOptionView(option.id(), option.text()))
                    .toList());
        }

        DesignBrief design = null;
        if (type == QuestionType.SYSTEM_DESIGN) {
            QuestionJsonCodec.GradingSpecDoc spec =
                    questionJson.readGradingSpec(version.getGradingSpecJson());
            design = new DesignBrief(spec.requirements(), spec.constraints(), spec.deliverable());
        }

        List<CodeTaskView> code = null;
        if (type == QuestionType.CODE || type == QuestionType.DEBUG) {
            code = resolved.codeTasks().stream()
                    .map(task -> new CodeTaskView(task.getLanguage().name(), task.getStarterCode()))
                    .toList();
        }

        AnswerView answerView = null;
        if (answer != null) {
            answerView = new AnswerView(sessionJson.readPayload(answer.getPayloadJson()),
                    answer.getVersionNo(),
                    answer.getUpdatedAt() == null ? answer.getCreatedAt() : answer.getUpdatedAt(),
                    answer.getSubmittedAt());
        }

        return new QuestionView(question.getPublicId(), version.getVersionNo(), type.name(),
                version.getTitle(), version.getStatement(), version.getDurationHintSec(),
                qcm, design, code, answerView);
    }

    /**
     * Validates an autosave payload against the pinned version and
     * returns its canonical stored form. 422 INVALID_ANSWER_PAYLOAD on
     * structural problems — never a 500.
     */
    public String validatePayload(ResolvedQuestion resolved, JsonNode payload) {
        if (payload == null || payload.isNull()) {
            throw invalid("The answer payload is required.");
        }
        switch (resolved.question().getType()) {
            case QCM -> validateQcm(resolved, payload);
            case QROC -> validateText(payload, MAX_TEXT_CHARS);
            case SYSTEM_DESIGN -> validateText(payload, MAX_DESIGN_CHARS);
            case CODE, DEBUG -> validateCode(resolved, payload);
            default -> throw invalid("Unsupported question type.");
        }
        return sessionJson.writePayload(payload);
    }

    private void validateQcm(ResolvedQuestion resolved, JsonNode payload) {
        JsonNode selected = payload.get("selectedOptionIds");
        if (selected == null || !selected.isArray()) {
            throw invalid("selectedOptionIds must be an array of option ids.");
        }
        QuestionJsonCodec.QcmOptionsDoc options =
                questionJson.readQcmOptions(resolved.version().getOptionsJson());
        Set<String> validIds = options.options().stream()
                .map(QuestionJsonCodec.QcmOptionDoc::id).collect(Collectors.toSet());
        Set<String> seen = new HashSet<>();
        for (JsonNode node : selected) {
            if (!node.isTextual() || !validIds.contains(node.asText())) {
                throw invalid("Unknown option id in the selection.");
            }
            if (!seen.add(node.asText())) {
                throw invalid("Duplicate option id in the selection.");
            }
        }
        if (options.mode() == com.acadelys.aia.question.domain.ChoiceMode.SINGLE
                && seen.size() > 1) {
            throw invalid("This question accepts a single selection.");
        }
    }

    private void validateText(JsonNode payload, int maxChars) {
        JsonNode text = payload.get("text");
        if (text == null || !text.isTextual()) {
            throw invalid("text must be a string.");
        }
        if (text.asText().length() > maxChars) {
            throw invalid("The answer exceeds the maximum length of " + maxChars + " characters.");
        }
    }

    private void validateCode(ResolvedQuestion resolved, JsonNode payload) {
        JsonNode language = payload.get("language");
        JsonNode code = payload.get("code");
        if (language == null || !language.isTextual() || code == null || !code.isTextual()) {
            throw invalid("language and code are required.");
        }
        boolean known = resolved.codeTasks().stream()
                .anyMatch(task -> task.getLanguage().name().equals(language.asText()));
        if (!known) {
            throw invalid("The language is not available for this question.");
        }
        if (code.asText().length() > MAX_CODE_CHARS) {
            throw invalid("The code exceeds the maximum length of " + MAX_CODE_CHARS
                    + " characters.");
        }
    }

    private ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                ErrorCodes.INVALID_ANSWER_PAYLOAD, message);
    }
}
