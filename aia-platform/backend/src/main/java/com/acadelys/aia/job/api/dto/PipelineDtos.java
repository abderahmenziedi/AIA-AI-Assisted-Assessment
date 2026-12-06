package com.acadelys.aia.job.api.dto;

import com.acadelys.aia.job.domain.PipelineStepType;
import com.acadelys.aia.job.domain.PipelineVersion;
import com.acadelys.aia.question.api.dto.QuestionBindingDtos.QuestionSelectionInput;
import com.acadelys.aia.question.api.dto.QuestionBindingDtos.QuestionSelectionView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Request/response models of the pipeline API. */
public final class PipelineDtos {

    private PipelineDtos() {
    }

    /**
     * Pipeline creation. Optionally seeded from a template: the template
     * definition is COPIED into the new draft (never shared).
     *
     * @param name       pipeline display name
     * @param templateId optional public id of a template to copy
     */
    public record CreatePipelineRequest(
            @NotBlank @Size(min = 3, max = 160) String name,
            String templateId) {
    }

    /**
     * Full draft save: the submitted step list REPLACES the draft's steps;
     * ordering is the array order (deterministic by construction). If no
     * draft exists yet, one is created as the next version.
     *
     * @param name  optional pipeline rename
     * @param steps ordered step list
     */
    public record SaveDraftRequest(
            @Size(min = 3, max = 160) String name,
            @NotNull @Size(max = 30) List<@Valid StepInput> steps) {

        public SaveDraftRequest {
            steps = steps == null ? null : List.copyOf(steps);
        }
    }

    /**
     * One step submitted by the editor.
     *
     * @param type              step type (controlled enum)
     * @param title             step title
     * @param durationSec       optional expected duration, 1 min – 8 h
     * @param config            optional extensible per-type configuration
     * @param questionSelection optional question binding (assessment steps
     *                          only); references are pinned to exact
     *                          published question versions on save
     */
    public record StepInput(
            @NotNull PipelineStepType type,
            @NotBlank @Size(max = 160) String title,
            @Min(60) @Max(28_800) Integer durationSec,
            Map<String, Object> config,
            @Valid QuestionSelectionInput questionSelection) {

        public StepInput {
            // Not Map.copyOf: extensible config may legitimately hold nulls.
            config = config == null ? null
                    : Collections.unmodifiableMap(new LinkedHashMap<>(config));
        }
    }

    /**
     * Pipeline head + the versions the builder needs. Historical versions
     * are listed as summaries and readable individually.
     *
     * @param id              public ULID
     * @param name            pipeline name
     * @param jobId           public ULID of the owning job
     * @param activeVersionNo currently active version number, nullable
     * @param draftVersionNo  current draft version number, nullable
     * @param versions        all versions, newest first
     * @param draft           full draft detail, nullable
     * @param active          full active-version detail, nullable
     */
    public record PipelineResponse(
            String id,
            String name,
            String jobId,
            Integer activeVersionNo,
            Integer draftVersionNo,
            List<VersionSummary> versions,
            VersionDetail draft,
            VersionDetail active) {

        public PipelineResponse {
            versions = versions == null ? List.of() : List.copyOf(versions);
        }
    }

    /**
     * Version list row.
     *
     * @param versionNo   version number
     * @param status      DRAFT / PUBLISHED / ARCHIVED
     * @param active      whether this is the head's active version
     * @param stepCount   number of steps
     * @param publishedAt publication timestamp, nullable
     * @param createdAt   creation timestamp
     */
    public record VersionSummary(
            int versionNo,
            PipelineVersion.Status status,
            boolean active,
            int stepCount,
            LocalDateTime publishedAt,
            LocalDateTime createdAt) {
    }

    /**
     * Full version content.
     *
     * @param versionNo   version number
     * @param status      DRAFT / PUBLISHED / ARCHIVED
     * @param active      whether this is the head's active version
     * @param publishedAt publication timestamp, nullable
     * @param steps       ordered steps
     */
    public record VersionDetail(
            int versionNo,
            PipelineVersion.Status status,
            boolean active,
            LocalDateTime publishedAt,
            List<StepView> steps) {

        public VersionDetail {
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }

    /**
     * One configured step.
     *
     * @param orderIdx          zero-based position
     * @param type              step type
     * @param title             step title
     * @param durationSec       expected duration, nullable
     * @param config            extensible configuration, nullable
     * @param questionSelection pinned question binding, nullable
     */
    public record StepView(
            int orderIdx,
            PipelineStepType type,
            String title,
            Integer durationSec,
            Map<String, Object> config,
            QuestionSelectionView questionSelection) {

        public StepView {
            // Not Map.copyOf: extensible config may legitimately hold nulls.
            config = config == null ? null
                    : Collections.unmodifiableMap(new LinkedHashMap<>(config));
        }
    }

    /**
     * "Save pipeline as template" request.
     *
     * @param name        template name
     * @param description optional description
     * @param pipelineId  public id of the source pipeline
     * @param versionNo   source version; defaults to the latest version
     */
    public record CreateTemplateRequest(
            @NotBlank @Size(min = 3, max = 160) String name,
            @Size(max = 2_000) String description,
            @NotBlank String pipelineId,
            Integer versionNo) {
    }

    /**
     * Template list row.
     *
     * @param id          public ULID
     * @param name        template name
     * @param description description, nullable
     * @param stepCount   number of steps in the definition
     * @param createdAt   creation timestamp
     */
    public record TemplateResponse(
            String id,
            String name,
            String description,
            int stepCount,
            LocalDateTime createdAt) {
    }

    /**
     * One step of a stored template definition, parsed from the JSON
     * document. The type stays a plain string: the template is a snapshot,
     * so a step keeps the type name it was saved with.
     *
     * @param type        step type name
     * @param title       step title
     * @param durationSec expected duration in seconds, nullable
     * @param config      extensible per-type configuration, nullable
     */
    public record TemplateStepView(
            String type,
            String title,
            Integer durationSec,
            Map<String, Object> config) {

        public TemplateStepView {
            // Not Map.copyOf: extensible config may legitimately hold nulls.
            config = config == null ? null
                    : Collections.unmodifiableMap(new LinkedHashMap<>(config));
        }
    }

    /**
     * Full template detail: the list-row metadata plus the parsed step
     * definition, in definition order.
     *
     * @param id          public ULID
     * @param name        template name
     * @param description description, nullable
     * @param stepCount   number of steps in the definition
     * @param createdAt   creation timestamp
     * @param steps       ordered steps of the definition
     */
    public record TemplateDetailResponse(
            String id,
            String name,
            String description,
            int stepCount,
            LocalDateTime createdAt,
            List<TemplateStepView> steps) {

        public TemplateDetailResponse {
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }
}
