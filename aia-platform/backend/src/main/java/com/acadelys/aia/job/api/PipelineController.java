package com.acadelys.aia.job.api;

import com.acadelys.aia.job.api.dto.PipelineDtos.CreatePipelineRequest;
import com.acadelys.aia.job.api.dto.PipelineDtos.PipelineResponse;
import com.acadelys.aia.job.api.dto.PipelineDtos.SaveDraftRequest;
import com.acadelys.aia.job.api.dto.PipelineDtos.VersionDetail;
import com.acadelys.aia.job.application.PipelineService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Versioned interview pipeline of a job. A job carries a single pipeline
 * (one versioned flow per job — cahier des charges); the collection-style
 * URL keeps the API stable if that rule is ever relaxed.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/jobs/{jobId}/pipelines")
@Tag(name = "Pipelines", description = "Versioned interview pipelines")
public class PipelineController {

    private final PipelineService pipelineService;

    public PipelineController(PipelineService pipelineService) {
        this.pipelineService = pipelineService;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PIPELINE_MANAGE')")
    @Operation(summary = "Create the job's pipeline", description = "Creates the pipeline with an "
            + "empty draft version 1, optionally seeded by copying a template. A job can have only "
            + "one pipeline (409 otherwise).")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Pipeline created"),
            @ApiResponse(responseCode = "404", description = "Job or template not found"),
            @ApiResponse(responseCode = "409", description = "Job already has a pipeline or is archived"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public ResponseEntity<PipelineResponse> create(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId, @Valid @RequestBody CreatePipelineRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(pipelineService.create(jobId, request));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PIPELINE_READ')")
    @Operation(summary = "List pipelines of a job", description = "Zero or one element today.")
    public List<PipelineResponse> list(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId) {
        return pipelineService.listForJob(jobId);
    }

    @GetMapping("/{pipelineId}")
    @PreAuthorize("hasAuthority('PIPELINE_READ')")
    @Operation(summary = "Get a pipeline", description = "Head, version list, and full detail of "
            + "the draft and active versions.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Pipeline detail"),
            @ApiResponse(responseCode = "404", description = "No such pipeline for this job")})
    public PipelineResponse get(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId, @PathVariable("pipelineId") String pipelineId) {
        return pipelineService.get(jobId, pipelineId);
    }

    @GetMapping("/{pipelineId}/versions/{versionNo}")
    @PreAuthorize("hasAuthority('PIPELINE_READ')")
    @Operation(summary = "Read one version", description = "Historical versions stay readable "
            + "forever — this answers \"what exact configuration was used?\".")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Version detail"),
            @ApiResponse(responseCode = "404", description = "No such version")})
    public VersionDetail getVersion(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId, @PathVariable("pipelineId") String pipelineId,
            @PathVariable("versionNo") int versionNo) {
        return pipelineService.getVersion(jobId, pipelineId, versionNo);
    }

    @PutMapping("/{pipelineId}/draft")
    @PreAuthorize("hasAuthority('PIPELINE_MANAGE')")
    @Operation(summary = "Save the draft", description = "Replaces the draft's steps with the "
            + "submitted ordered list (add/edit/reorder/remove in one atomic save). If no draft "
            + "exists, the next version is created — published versions are never touched.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Draft saved"),
            @ApiResponse(responseCode = "404", description = "No such pipeline for this job"),
            @ApiResponse(responseCode = "409", description = "Job archived"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public PipelineResponse saveDraft(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId, @PathVariable("pipelineId") String pipelineId,
            @Valid @RequestBody SaveDraftRequest request) {
        return pipelineService.saveDraft(jobId, pipelineId, request);
    }

    @DeleteMapping("/{pipelineId}/draft")
    @PreAuthorize("hasAuthority('PIPELINE_MANAGE')")
    @Operation(summary = "Discard the draft", description = "Deletes the draft version and its "
            + "steps. Published versions have no delete path.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Draft discarded"),
            @ApiResponse(responseCode = "404", description = "No draft exists")})
    public PipelineResponse discardDraft(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId, @PathVariable("pipelineId") String pipelineId) {
        return pipelineService.discardDraft(jobId, pipelineId);
    }

    @PostMapping("/{pipelineId}/versions/{versionNo}/activate")
    @PreAuthorize("hasAuthority('PIPELINE_MANAGE')")
    @Operation(summary = "Activate a version", description = "Validates the draft, publishes it "
            + "(immutable from then on) and moves the active pointer — atomically. Optimistic "
            + "locking turns concurrent activations into a 409 for the loser; two active versions "
            + "cannot coexist.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Version activated"),
            @ApiResponse(responseCode = "404", description = "No such version"),
            @ApiResponse(responseCode = "409", description = "Version already published, job archived, "
                    + "or concurrent modification"),
            @ApiResponse(responseCode = "422", description = "Pipeline not activatable (e.g. no steps)")})
    public PipelineResponse activate(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId, @PathVariable("pipelineId") String pipelineId,
            @PathVariable("versionNo") int versionNo) {
        return pipelineService.activate(jobId, pipelineId, versionNo);
    }
}
