package com.acadelys.aia.question.application;

import com.acadelys.aia.question.domain.ChoiceMode;
import com.acadelys.aia.question.domain.QuestionSelectionMode;
import com.acadelys.aia.question.domain.SubmissionType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Serialization of the question module's JSON document columns (§11.9
 * policy: JSON only for genuinely polymorphic/extensible payloads). The
 * document shapes are versioned implicitly by these records — reading is
 * defensive so one corrupt row can never break a list endpoint.
 */
@Component
public class QuestionJsonCodec {

    private static final Logger log = LoggerFactory.getLogger(QuestionJsonCodec.class);

    /** options_json of QCM versions: candidate-visible rendering data. */
    public record QcmOptionsDoc(ChoiceMode mode, List<QcmOptionDoc> options) {

        public QcmOptionsDoc {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    /** One rendered QCM option ("o1", "Spring manages beans…"). */
    public record QcmOptionDoc(String id, String text) {
    }

    /** answer_key_json of QCM versions — server-side only. */
    public record QcmAnswerKeyDoc(List<String> correctOptionIds, String explanation) {

        public QcmAnswerKeyDoc {
            correctOptionIds = correctOptionIds == null ? List.of() : List.copyOf(correctOptionIds);
        }
    }

    /** answer_key_json of QROC versions — server-side only. */
    public record QrocAnswerKeyDoc(String expectedAnswer, List<String> acceptedAnswers,
            boolean caseSensitive) {

        public QrocAnswerKeyDoc {
            acceptedAnswers = acceptedAnswers == null ? List.of() : List.copyOf(acceptedAnswers);
        }
    }

    /** grading_spec_json: points + the SYSTEM_DESIGN brief fields. */
    public record GradingSpecDoc(Integer points, List<String> requirements, List<String> constraints,
            String deliverable, List<SubmissionType> submissionTypes) {

        public GradingSpecDoc {
            requirements = requirements == null ? null : List.copyOf(requirements);
            constraints = constraints == null ? null : List.copyOf(constraints);
            submissionTypes = submissionTypes == null ? null : List.copyOf(submissionTypes);
        }
    }

    /** limits_json of code tasks (runner limits, future phase). */
    public record CodeLimitsDoc(Integer timeLimitSec, Integer memoryLimitMb) {
    }

    /** test_visibility_json of code tasks. */
    public record TestVisibilityDoc(boolean hidden) {
    }

    /** question_selection_json of pipeline steps: mode + draw size only. */
    public record SelectionConfigDoc(QuestionSelectionMode mode, Integer poolSize) {
    }

    private final ObjectMapper objectMapper;

    public QuestionJsonCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String write(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unserializable JSON document", exception);
        }
    }

    public QcmOptionsDoc readQcmOptions(String json) {
        return read(json, new TypeReference<>() {
        }, new QcmOptionsDoc(ChoiceMode.SINGLE, List.of()));
    }

    public QcmAnswerKeyDoc readQcmAnswerKey(String json) {
        return read(json, new TypeReference<>() {
        }, new QcmAnswerKeyDoc(List.of(), null));
    }

    public QrocAnswerKeyDoc readQrocAnswerKey(String json) {
        return read(json, new TypeReference<>() {
        }, new QrocAnswerKeyDoc(null, List.of(), false));
    }

    public GradingSpecDoc readGradingSpec(String json) {
        return read(json, new TypeReference<>() {
        }, new GradingSpecDoc(null, null, null, null, null));
    }

    public CodeLimitsDoc readCodeLimits(String json) {
        return read(json, new TypeReference<>() {
        }, new CodeLimitsDoc(null, null));
    }

    public TestVisibilityDoc readTestVisibility(String json) {
        return read(json, new TypeReference<>() {
        }, new TestVisibilityDoc(true));
    }

    public SelectionConfigDoc readSelectionConfig(String json) {
        return read(json, new TypeReference<>() {
        }, new SelectionConfigDoc(QuestionSelectionMode.FIXED, null));
    }

    private <T> T read(String json, TypeReference<T> type, T fallback) {
        if (json == null) {
            return fallback;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException exception) {
            log.warn("Unreadable question JSON document column; returning fallback.", exception);
            return fallback;
        }
    }
}
