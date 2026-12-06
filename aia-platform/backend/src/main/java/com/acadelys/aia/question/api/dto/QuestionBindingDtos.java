package com.acadelys.aia.question.api.dto;

import com.acadelys.aia.question.domain.QuestionSelectionMode;
import com.acadelys.aia.question.domain.QuestionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Question ↔ pipeline-step binding models. Owned by the question module so
 * the dependency direction stays job → question. References are PINNED to
 * exact question versions when a pipeline draft is saved (§11.7).
 */
public final class QuestionBindingDtos {

    private QuestionBindingDtos() {
    }

    /**
     * One question reference submitted by the pipeline builder.
     *
     * @param questionId public id of an active question in the organization
     * @param versionNo  explicit published version to pin; defaults to the
     *                   question's current published version
     */
    public record QuestionRefInput(
            @NotBlank String questionId,
            @Min(1) Integer versionNo) {
    }

    /**
     * Question selection of one pipeline step.
     *
     * @param mode      FIXED (exact ordered set) or POOL (future draw)
     * @param poolSize  questions drawn per candidate (POOL mode only)
     * @param questions ordered question references (max 50)
     */
    public record QuestionSelectionInput(
            @NotNull QuestionSelectionMode mode,
            @Min(1) @Max(50) Integer poolSize,
            @NotNull @Size(min = 1, max = 50) List<@Valid QuestionRefInput> questions) {

        public QuestionSelectionInput {
            questions = questions == null ? null : List.copyOf(questions);
        }
    }

    /**
     * One bound question as displayed in the pipeline builder.
     *
     * @param questionId public id
     * @param versionNo  pinned version number
     * @param title      pinned version title
     * @param type       question type
     * @param difficulty pinned version difficulty (1–4)
     * @param skills     pinned version skill names
     * @param archived   whether the question head has been archived since
     *                   binding (blocks activation)
     */
    public record BoundQuestionView(
            String questionId,
            int versionNo,
            String title,
            QuestionType type,
            int difficulty,
            List<String> skills,
            boolean archived) {

        public BoundQuestionView {
            skills = skills == null ? List.of() : List.copyOf(skills);
        }
    }

    /**
     * Question selection of one step as returned by the pipeline API.
     *
     * @param mode      FIXED or POOL
     * @param poolSize  draw size (POOL mode), nullable
     * @param questions pinned questions in order
     */
    public record QuestionSelectionView(
            QuestionSelectionMode mode,
            Integer poolSize,
            List<BoundQuestionView> questions) {

        public QuestionSelectionView {
            questions = questions == null ? List.of() : List.copyOf(questions);
        }
    }
}
