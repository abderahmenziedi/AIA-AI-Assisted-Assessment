package com.acadelys.aia.job.api;

import com.acadelys.aia.common.web.PageResponse;
import com.acadelys.aia.job.api.dto.ChangeJobStatusRequest;
import com.acadelys.aia.job.api.dto.CreateJobRequest;
import com.acadelys.aia.job.api.dto.JobResponse;
import com.acadelys.aia.job.api.dto.JobSummaryResponse;
import com.acadelys.aia.job.api.dto.UpdateJobRequest;
import com.acadelys.aia.job.application.JobService;
import com.acadelys.aia.job.domain.JobStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tenant-scoped job endpoints. The {@code orgId} path segment is validated
 * by the organization context filter before any method here runs; method
 * security then checks the JOB_* permission of the caller's role. All
 * business rules live in the service/domain — this controller is thin.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/jobs")
@Tag(name = "Jobs", description = "Job postings of the active organization")
public class JobController {

    private final JobService jobService;

    public JobController(JobService jobService) {
        this.jobService = jobService;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('JOB_CREATE')")
    @Operation(summary = "Create a job", description = "Creates a job in DRAFT status. "
            + "Requires the JOB_CREATE permission in the addressed organization.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Job created"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing JOB_CREATE"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public ResponseEntity<JobResponse> create(@PathVariable("orgId") String orgId,
            @Valid @RequestBody CreateJobRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(jobService.create(request));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('JOB_READ')")
    @Operation(summary = "List jobs", description = "Paginated, filterable job list. "
            + "Sorting is restricted to createdAt, updatedAt, title and status; ordering is "
            + "deterministic (id tiebreaker). Archived jobs are excluded unless archived=true.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Job page"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing JOB_READ")})
    public PageResponse<JobSummaryResponse> list(
            @PathVariable("orgId") String orgId,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, 1–100") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "createdAt | updatedAt | title | status")
            @RequestParam(defaultValue = "createdAt") String sort,
            @Parameter(description = "asc | desc") @RequestParam(defaultValue = "desc") String direction,
            @Parameter(description = "Optional status filter") @RequestParam(required = false) JobStatus status,
            @Parameter(description = "Case-insensitive title search") @RequestParam(required = false) String q,
            @Parameter(description = "true lists archived jobs instead of active ones")
            @RequestParam(defaultValue = "false") boolean archived) {
        return jobService.list(page, size, sort, direction, status, q, archived);
    }

    @GetMapping("/{jobId}")
    @PreAuthorize("hasAuthority('JOB_READ')")
    @Operation(summary = "Get a job")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Job detail"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization")})
    public JobResponse get(@PathVariable("orgId") String orgId, @PathVariable("jobId") String jobId) {
        return jobService.get(jobId);
    }

    @PatchMapping("/{jobId}")
    @PreAuthorize("hasAuthority('JOB_UPDATE')")
    @Operation(summary = "Update job content", description = "Replaces the editable content fields. "
            + "Status is not editable here — use the status endpoint. Archived jobs are read-only (409).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Job updated"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization"),
            @ApiResponse(responseCode = "409", description = "Job is archived"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public JobResponse update(@PathVariable("orgId") String orgId, @PathVariable("jobId") String jobId,
            @Valid @RequestBody UpdateJobRequest request) {
        return jobService.update(jobId, request);
    }

    @PostMapping("/{jobId}/status")
    @PreAuthorize("hasAuthority('JOB_UPDATE')")
    @Operation(summary = "Change job status", description = "Controlled transitions only: "
            + "DRAFT→OPEN, OPEN⇄PAUSED, OPEN/PAUSED→CLOSED, CLOSED→OPEN. Anything else is rejected.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Status changed"),
            @ApiResponse(responseCode = "409", description = "Illegal transition or archived job")})
    public JobResponse changeStatus(@PathVariable("orgId") String orgId, @PathVariable("jobId") String jobId,
            @Valid @RequestBody ChangeJobStatusRequest request) {
        return jobService.changeStatus(jobId, request);
    }

    @PostMapping("/{jobId}/archive")
    @PreAuthorize("hasAuthority('JOB_DELETE')")
    @Operation(summary = "Archive a job", description = "Only DRAFT or CLOSED jobs can be archived; "
            + "an archived job is read-only and hidden from default lists.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Job archived"),
            @ApiResponse(responseCode = "409", description = "Job is OPEN/PAUSED or already archived")})
    public JobResponse archive(@PathVariable("orgId") String orgId, @PathVariable("jobId") String jobId) {
        return jobService.archive(jobId);
    }

    @PostMapping("/{jobId}/restore")
    @PreAuthorize("hasAuthority('JOB_DELETE')")
    @Operation(summary = "Restore an archived job", description = "The job resumes in its pre-archive status.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Job restored"),
            @ApiResponse(responseCode = "409", description = "Job is not archived")})
    public JobResponse restore(@PathVariable("orgId") String orgId, @PathVariable("jobId") String jobId) {
        return jobService.restore(jobId);
    }
}
