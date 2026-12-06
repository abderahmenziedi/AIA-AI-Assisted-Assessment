package com.acadelys.aia.question.application;

import com.acadelys.aia.common.error.ApiErrorResponse.FieldError;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.question.api.dto.QuestionDtos.CodeTaskInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.QcmInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.SkillWeightInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.VersionContentInput;
import com.acadelys.aia.question.domain.ChoiceMode;
import com.acadelys.aia.question.domain.CodeLanguage;
import com.acadelys.aia.question.domain.QuestionType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Type-specific content validation, one place for every question type (no
 * per-type switches in controllers). Two strictness levels:
 *
 * <ul>
 *   <li><b>Draft save</b> — structural integrity only (right content block
 *       for the type, valid references, no duplicates, weights summing to
 *       1). Incomplete drafts are allowed: authoring is iterative.</li>
 *   <li><b>Publish</b> — completeness on top of structure. An invalid
 *       question can never become PUBLISHED, hence never reach a pipeline
 *       or a future candidate.</li>
 * </ul>
 */
@Component
public class QuestionContentValidator {

    /** Structural validation on every draft save. Throws 422 on failure. */
    public void validateDraft(QuestionType type, VersionContentInput content) {
        List<FieldError> errors = new ArrayList<>();
        checkStructure(type, content, errors);
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    "The question content is invalid.", errors, null);
        }
    }

    /** Structure + completeness before publishing. Throws 422 on failure. */
    public void validateForPublish(QuestionType type, VersionContentInput content) {
        List<FieldError> errors = new ArrayList<>();
        checkStructure(type, content, errors);
        checkCompleteness(type, content, errors);
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.QUESTION_NOT_PUBLISHABLE,
                    "The question version cannot be published.", errors, null);
        }
    }

    // ------------------------------------------------------------------
    // Structure (always enforced)
    // ------------------------------------------------------------------

    private void checkStructure(QuestionType type, VersionContentInput content,
            List<FieldError> errors) {
        rejectForeignBlocks(type, content, errors);
        if (content.qcm() != null) {
            checkQcmStructure(content.qcm(), errors);
        }
        if (content.codeTasks() != null) {
            checkCodeTasksStructure(content.codeTasks(), errors);
        }
        checkSkillWeights(content.skills(), errors);
    }

    /** A QCM must not carry code tasks, a CODE question no QCM block, etc. */
    private void rejectForeignBlocks(QuestionType type, VersionContentInput content,
            List<FieldError> errors) {
        if (content.qcm() != null && type != QuestionType.QCM) {
            errors.add(new FieldError("content.qcm", "TYPE_MISMATCH",
                    "a " + type + " question cannot carry a QCM block"));
        }
        if (content.qroc() != null && type != QuestionType.QROC) {
            errors.add(new FieldError("content.qroc", "TYPE_MISMATCH",
                    "a " + type + " question cannot carry a QROC block"));
        }
        if (content.codeTasks() != null && !content.codeTasks().isEmpty()
                && type != QuestionType.CODE && type != QuestionType.DEBUG) {
            errors.add(new FieldError("content.codeTasks", "TYPE_MISMATCH",
                    "a " + type + " question cannot carry code tasks"));
        }
        if (content.systemDesign() != null && type != QuestionType.SYSTEM_DESIGN) {
            errors.add(new FieldError("content.systemDesign", "TYPE_MISMATCH",
                    "a " + type + " question cannot carry a system-design block"));
        }
    }

    private void checkQcmStructure(QcmInput qcm, List<FieldError> errors) {
        Set<String> texts = new HashSet<>();
        for (int index = 0; index < qcm.options().size(); index++) {
            String normalized = qcm.options().get(index).text().trim().toLowerCase(Locale.ROOT);
            if (!texts.add(normalized)) {
                errors.add(new FieldError("content.qcm.options[" + index + "]", "DUPLICATE",
                        "duplicate option text"));
            }
        }
        Set<Integer> seen = new HashSet<>();
        for (Integer correct : qcm.correctOptions()) {
            if (correct >= qcm.options().size()) {
                errors.add(new FieldError("content.qcm.correctOptions", "INVALID_REFERENCE",
                        "correct option index " + correct + " does not reference an option"));
            }
            if (!seen.add(correct)) {
                errors.add(new FieldError("content.qcm.correctOptions", "DUPLICATE",
                        "duplicate correct option index " + correct));
            }
        }
        if (qcm.mode() == ChoiceMode.SINGLE && qcm.correctOptions().size() > 1) {
            errors.add(new FieldError("content.qcm.correctOptions", "INVALID",
                    "a single-choice QCM must have exactly one correct option"));
        }
    }

    private void checkCodeTasksStructure(List<CodeTaskInput> tasks, List<FieldError> errors) {
        Set<CodeLanguage> languages = new HashSet<>();
        for (int index = 0; index < tasks.size(); index++) {
            if (!languages.add(tasks.get(index).language())) {
                errors.add(new FieldError("content.codeTasks[" + index + "].language", "DUPLICATE",
                        "duplicate language " + tasks.get(index).language()));
            }
        }
    }

    /** Weights are deterministic fractions that must sum to exactly 1. */
    private void checkSkillWeights(List<SkillWeightInput> skills, List<FieldError> errors) {
        if (skills == null || skills.isEmpty()) {
            return;
        }
        Set<String> ids = new HashSet<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (int index = 0; index < skills.size(); index++) {
            SkillWeightInput skill = skills.get(index);
            if (!ids.add(skill.skillId())) {
                errors.add(new FieldError("content.skills[" + index + "]", "DUPLICATE",
                        "duplicate skill mapping"));
            }
            sum = sum.add(skill.weight());
        }
        if (sum.compareTo(BigDecimal.ONE) != 0) {
            errors.add(new FieldError("content.skills", "WEIGHT_SUM",
                    "skill weights must sum to exactly 1 (got " + sum.stripTrailingZeros()
                            .toPlainString() + ")"));
        }
    }

    // ------------------------------------------------------------------
    // Completeness (publish only)
    // ------------------------------------------------------------------

    private void checkCompleteness(QuestionType type, VersionContentInput content,
            List<FieldError> errors) {
        if (isBlank(content.statement())) {
            errors.add(new FieldError("content.statement", "REQUIRED",
                    "a statement is required to publish"));
        }
        if (content.skills() == null || content.skills().isEmpty()) {
            errors.add(new FieldError("content.skills", "REQUIRED",
                    "at least one skill mapping is required to publish (architecture invariant)"));
        }
        switch (type) {
            case QCM -> checkQcmCompleteness(content, errors);
            case QROC -> checkQrocCompleteness(content, errors);
            case CODE -> checkCodeCompleteness(content, false, errors);
            case DEBUG -> checkCodeCompleteness(content, true, errors);
            case SYSTEM_DESIGN -> checkSystemDesignCompleteness(content, errors);
            default -> throw new IllegalStateException("Unhandled question type " + type);
        }
    }

    private void checkQcmCompleteness(VersionContentInput content, List<FieldError> errors) {
        if (content.qcm() == null) {
            errors.add(new FieldError("content.qcm", "REQUIRED", "the QCM block is required"));
            return;
        }
        if (content.qcm().correctOptions().isEmpty()) {
            errors.add(new FieldError("content.qcm.correctOptions", "REQUIRED",
                    "at least one correct option is required to publish"));
        }
    }

    private void checkQrocCompleteness(VersionContentInput content, List<FieldError> errors) {
        if (content.qroc() == null || isBlank(content.qroc().expectedAnswer())) {
            errors.add(new FieldError("content.qroc.expectedAnswer", "REQUIRED",
                    "an expected answer is required to publish a QROC question"));
        }
    }

    private void checkCodeCompleteness(VersionContentInput content, boolean requireStarterCode,
            List<FieldError> errors) {
        if (content.codeTasks() == null || content.codeTasks().isEmpty()) {
            errors.add(new FieldError("content.codeTasks", "REQUIRED",
                    "at least one language task is required to publish"));
            return;
        }
        for (int index = 0; index < content.codeTasks().size(); index++) {
            CodeTaskInput task = content.codeTasks().get(index);
            if (isBlank(task.testBundleRef())) {
                errors.add(new FieldError("content.codeTasks[" + index + "].testBundleRef",
                        "REQUIRED", "a test bundle reference is required to publish"));
            }
            if (requireStarterCode && isBlank(task.starterCode())) {
                errors.add(new FieldError("content.codeTasks[" + index + "].starterCode",
                        "REQUIRED", "the buggy starter code is required for a DEBUG question"));
            }
        }
    }

    private void checkSystemDesignCompleteness(VersionContentInput content,
            List<FieldError> errors) {
        if (content.systemDesign() == null || content.systemDesign().requirements() == null
                || content.systemDesign().requirements().isEmpty()) {
            errors.add(new FieldError("content.systemDesign.requirements", "REQUIRED",
                    "at least one requirement is required to publish a system-design question"));
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
