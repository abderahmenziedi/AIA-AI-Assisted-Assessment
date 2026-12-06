package com.acadelys.aia.question.api.dto;

import com.acadelys.aia.question.domain.AntiCheatLevel;
import com.acadelys.aia.question.domain.ChoiceMode;
import com.acadelys.aia.question.domain.CodeLanguage;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.domain.SubmissionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Request/response models of the question bank API. All content models are
 * RECRUITER-facing: answer keys, accepted answers and test references are
 * intentionally present here and must never be reused for future candidate
 * endpoints (those will get dedicated, key-free DTOs).
 */
public final class QuestionDtos {

    private QuestionDtos() {
    }

    // ------------------------------------------------------------------
    // Type-specific content blocks (authoring input)
    // ------------------------------------------------------------------

    /**
     * One QCM option; ids are assigned server-side by position (o1..oN).
     *
     * @param text option text shown to the candidate
     */
    public record QcmOptionInput(@NotBlank @Size(max = 1_000) String text) {
    }

    /**
     * QCM content: options + answer key.
     *
     * @param mode           SINGLE or MULTIPLE choice
     * @param options        2–10 options
     * @param correctOptions zero-based indexes of the correct options
     * @param explanation    optional recruiter/feedback explanation
     */
    public record QcmInput(
            @NotNull ChoiceMode mode,
            @NotNull @Size(min = 2, max = 10) List<@Valid QcmOptionInput> options,
            @NotNull @Size(max = 10) List<@NotNull @Min(0) @Max(9) Integer> correctOptions,
            @Size(max = 4_000) String explanation) {

        public QcmInput {
            options = options == null ? null : List.copyOf(options);
            correctOptions = correctOptions == null ? null : List.copyOf(correctOptions);
        }
    }

    /**
     * QROC evaluation configuration (deterministic; semantic/AI grading is
     * a later phase — this model only stores what it will need).
     *
     * @param expectedAnswer  reference answer
     * @param acceptedAnswers optional additional accepted answers
     * @param caseSensitive   whether future matching is case-sensitive
     */
    public record QrocInput(
            @Size(max = 4_000) String expectedAnswer,
            @Size(max = 20) List<@NotBlank @Size(max = 500) String> acceptedAnswers,
            boolean caseSensitive) {

        public QrocInput {
            acceptedAnswers = acceptedAnswers == null ? null : List.copyOf(acceptedAnswers);
        }
    }

    /**
     * One per-language task of a CODE/DEBUG question. For DEBUG questions
     * the starter code IS the buggy code.
     *
     * @param language      controlled language enum
     * @param starterCode   starter/buggy code shown to the candidate
     * @param testBundleRef object-storage reference of the test bundle
     * @param timeLimitSec  runner time limit (1 s – 15 min)
     * @param memoryLimitMb runner memory limit (16 MB – 4 GB)
     * @param hiddenTests   whether tests stay hidden from candidates
     */
    public record CodeTaskInput(
            @NotNull CodeLanguage language,
            @Size(max = 30_000) String starterCode,
            @Size(max = 500) String testBundleRef,
            @Min(1) @Max(900) Integer timeLimitSec,
            @Min(16) @Max(4_096) Integer memoryLimitMb,
            Boolean hiddenTests) {
    }

    /**
     * SYSTEM_DESIGN content: the brief the candidate works against.
     *
     * @param requirements    functional requirements (1–20)
     * @param constraints     optional non-functional constraints
     * @param deliverable     what the candidate must produce
     * @param submissionTypes allowed deliverable formats
     */
    public record SystemDesignInput(
            @Size(max = 20) List<@NotBlank @Size(max = 500) String> requirements,
            @Size(max = 20) List<@NotBlank @Size(max = 500) String> constraints,
            @Size(max = 2_000) String deliverable,
            @Size(max = 4) List<@NotNull SubmissionType> submissionTypes) {

        public SystemDesignInput {
            requirements = requirements == null ? null : List.copyOf(requirements);
            constraints = constraints == null ? null : List.copyOf(constraints);
            submissionTypes = submissionTypes == null ? null : List.copyOf(submissionTypes);
        }
    }

    /**
     * Weighted skill mapping entry; weights across the list must sum to 1.
     *
     * @param skillId public id of an active skill in the organization
     * @param weight  deterministic fraction (0 &lt; w ≤ 1)
     */
    public record SkillWeightInput(
            @NotBlank String skillId,
            @NotNull @DecimalMin("0.0001") @DecimalMax("1") BigDecimal weight) {
    }

    /**
     * Full content of one question version. Exactly the block matching the
     * question's type must be provided (qcm / qroc / codeTasks / systemDesign
     * — QROC only needs the statement fields, its block is optional).
     *
     * @param title           short bank title
     * @param statement       full problem statement (markdown-friendly)
     * @param difficulty      controlled scale 1 Beginner … 4 Expert
     * @param durationHintSec expected solving time hint
     * @param points          optional scoring points hint
     * @param skills          weighted skill mapping (sum = 1 when present)
     * @param qcm             QCM block
     * @param qroc            QROC block
     * @param codeTasks       CODE/DEBUG per-language tasks
     * @param systemDesign    SYSTEM_DESIGN block
     */
    public record VersionContentInput(
            @NotBlank @Size(min = 3, max = 200) String title,
            @Size(max = 30_000) String statement,
            @NotNull @Min(1) @Max(4) Integer difficulty,
            @Min(30) @Max(28_800) Integer durationHintSec,
            @Min(0) @Max(1_000) Integer points,
            @Size(max = 10) List<@Valid SkillWeightInput> skills,
            @Valid QcmInput qcm,
            @Valid QrocInput qroc,
            @Size(max = 7) List<@Valid CodeTaskInput> codeTasks,
            @Valid SystemDesignInput systemDesign) {

        public VersionContentInput {
            skills = skills == null ? null : List.copyOf(skills);
            codeTasks = codeTasks == null ? null : List.copyOf(codeTasks);
        }
    }

    // ------------------------------------------------------------------
    // Requests
    // ------------------------------------------------------------------

    /**
     * Question creation: head metadata + the content of draft version 1.
     *
     * @param type           question type, fixed for the question's lifetime
     * @param antiCheatLevel controlled anti-cheat sensitivity (default MEDIUM)
     * @param tags           normalized discovery tags
     * @param content        draft version 1 content
     */
    public record CreateQuestionRequest(
            @NotNull QuestionType type,
            AntiCheatLevel antiCheatLevel,
            @Size(max = 10) List<@NotBlank @Size(max = 60) String> tags,
            @NotNull @Valid VersionContentInput content) {

        public CreateQuestionRequest {
            tags = tags == null ? null : List.copyOf(tags);
        }
    }

    /**
     * Head metadata update (content changes go through version endpoints).
     *
     * @param antiCheatLevel new anti-cheat level
     * @param tags           replacement tag list
     */
    public record UpdateQuestionRequest(
            AntiCheatLevel antiCheatLevel,
            @Size(max = 10) List<@NotBlank @Size(max = 60) String> tags) {

        public UpdateQuestionRequest {
            tags = tags == null ? null : List.copyOf(tags);
        }
    }

    /**
     * Draft version content replacement (only DRAFT versions are editable).
     *
     * @param content full replacement content
     */
    public record UpdateVersionRequest(@NotNull @Valid VersionContentInput content) {
    }

    // ------------------------------------------------------------------
    // Responses (recruiter-facing; includes answer keys by design)
    // ------------------------------------------------------------------

    /**
     * Weighted skill of a version.
     *
     * @param skillId  public id
     * @param name     skill display name
     * @param archived whether the skill has been archived since mapping
     * @param weight   deterministic fraction
     */
    public record SkillWeightView(String skillId, String name, boolean archived, BigDecimal weight) {
    }

    /**
     * Rendered QCM option.
     *
     * @param id   stable option id ("o1"…)
     * @param text option text
     */
    public record QcmOptionView(String id, String text) {
    }

    /**
     * QCM content view. correctOptionIds/explanation are recruiter-only.
     *
     * @param mode             SINGLE or MULTIPLE
     * @param options          rendered options
     * @param correctOptionIds ids of the correct options (answer key)
     * @param explanation      recruiter/feedback explanation, nullable
     */
    public record QcmView(ChoiceMode mode, List<QcmOptionView> options,
            List<String> correctOptionIds, String explanation) {

        public QcmView {
            options = options == null ? List.of() : List.copyOf(options);
            correctOptionIds = correctOptionIds == null ? List.of() : List.copyOf(correctOptionIds);
        }
    }

    /**
     * QROC evaluation view (entirely recruiter-only).
     *
     * @param expectedAnswer  reference answer, nullable
     * @param acceptedAnswers additional accepted answers
     * @param caseSensitive   matching case sensitivity
     */
    public record QrocView(String expectedAnswer, List<String> acceptedAnswers, boolean caseSensitive) {

        public QrocView {
            acceptedAnswers = acceptedAnswers == null ? List.of() : List.copyOf(acceptedAnswers);
        }
    }

    /**
     * CODE/DEBUG per-language task view.
     *
     * @param language      task language
     * @param starterCode   starter/buggy code, nullable
     * @param testBundleRef object-storage test reference (recruiter-only)
     * @param timeLimitSec  runner time limit, nullable
     * @param memoryLimitMb runner memory limit, nullable
     * @param hiddenTests   whether tests stay hidden from candidates
     */
    public record CodeTaskView(CodeLanguage language, String starterCode, String testBundleRef,
            Integer timeLimitSec, Integer memoryLimitMb, boolean hiddenTests) {
    }

    /**
     * SYSTEM_DESIGN content view.
     *
     * @param requirements    functional requirements
     * @param constraints     non-functional constraints
     * @param deliverable     expected deliverable, nullable
     * @param submissionTypes allowed deliverable formats
     */
    public record SystemDesignView(List<String> requirements, List<String> constraints,
            String deliverable, List<SubmissionType> submissionTypes) {

        public SystemDesignView {
            requirements = requirements == null ? List.of() : List.copyOf(requirements);
            constraints = constraints == null ? List.of() : List.copyOf(constraints);
            submissionTypes = submissionTypes == null ? List.of() : List.copyOf(submissionTypes);
        }
    }

    /**
     * Full content of one version.
     *
     * @param versionNo       version number
     * @param status          DRAFT / PUBLISHED / ARCHIVED
     * @param current         whether this is the head's published version
     * @param title           bank title
     * @param statement       problem statement, nullable
     * @param difficulty      1–4
     * @param durationHintSec solving time hint, nullable
     * @param points          scoring points hint, nullable
     * @param skills          weighted skill mapping
     * @param qcm             QCM block, nullable
     * @param qroc            QROC block, nullable
     * @param codeTasks       CODE/DEBUG tasks (empty for other types)
     * @param systemDesign    SYSTEM_DESIGN block, nullable
     * @param publishedAt     publication timestamp, nullable
     * @param createdAt       creation timestamp
     * @param updatedAt       last edit timestamp, nullable
     */
    public record VersionView(
            int versionNo,
            QuestionVersion.Status status,
            boolean current,
            String title,
            String statement,
            int difficulty,
            Integer durationHintSec,
            Integer points,
            List<SkillWeightView> skills,
            QcmView qcm,
            QrocView qroc,
            List<CodeTaskView> codeTasks,
            SystemDesignView systemDesign,
            LocalDateTime publishedAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {

        public VersionView {
            skills = skills == null ? List.of() : List.copyOf(skills);
            codeTasks = codeTasks == null ? List.of() : List.copyOf(codeTasks);
        }
    }

    /**
     * Version history row.
     *
     * @param versionNo   version number
     * @param status      DRAFT / PUBLISHED / ARCHIVED
     * @param current     whether this is the head's published version
     * @param title       version title
     * @param difficulty  1–4
     * @param publishedAt publication timestamp, nullable
     * @param createdAt   creation timestamp
     */
    public record VersionSummaryView(int versionNo, QuestionVersion.Status status, boolean current,
            String title, int difficulty, LocalDateTime publishedAt, LocalDateTime createdAt) {
    }

    /**
     * Bank list row: head metadata + latest-version snapshot.
     *
     * @param id               public ULID
     * @param type             question type
     * @param lifecycle        DRAFT / ACTIVE / ARCHIVED
     * @param antiCheatLevel   anti-cheat sensitivity
     * @param title            latest version title
     * @param difficulty       latest version difficulty, nullable
     * @param tags             normalized tags
     * @param skills           latest version skill names
     * @param currentVersionNo published version number, nullable
     * @param draftVersionNo   draft version number, nullable
     * @param versionCount     number of versions
     * @param createdAt        creation timestamp
     * @param updatedAt        last update timestamp, nullable
     */
    public record QuestionSummaryResponse(
            String id,
            QuestionType type,
            Question.Lifecycle lifecycle,
            AntiCheatLevel antiCheatLevel,
            String title,
            Integer difficulty,
            List<String> tags,
            List<String> skills,
            Integer currentVersionNo,
            Integer draftVersionNo,
            int versionCount,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {

        public QuestionSummaryResponse {
            tags = tags == null ? List.of() : List.copyOf(tags);
            skills = skills == null ? List.of() : List.copyOf(skills);
        }
    }

    /**
     * Question detail: head + version history + full draft/current content.
     *
     * @param id               public ULID
     * @param type             question type
     * @param lifecycle        DRAFT / ACTIVE / ARCHIVED
     * @param antiCheatLevel   anti-cheat sensitivity
     * @param tags             normalized tags
     * @param currentVersionNo published version number, nullable
     * @param draftVersionNo   draft version number, nullable
     * @param versions         all versions, newest first
     * @param draft            full draft content, nullable
     * @param current          full published content, nullable
     * @param variantOfQuestionId public id of the variant's parent question
     *                         (B5 AI variants), nullable for plain questions
     * @param createdAt        creation timestamp
     * @param updatedAt        last update timestamp, nullable
     */
    public record QuestionDetailResponse(
            String id,
            QuestionType type,
            Question.Lifecycle lifecycle,
            AntiCheatLevel antiCheatLevel,
            List<String> tags,
            Integer currentVersionNo,
            Integer draftVersionNo,
            List<VersionSummaryView> versions,
            VersionView draft,
            VersionView current,
            String variantOfQuestionId,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {

        public QuestionDetailResponse {
            tags = tags == null ? List.of() : List.copyOf(tags);
            versions = versions == null ? List.of() : List.copyOf(versions);
        }
    }
}
