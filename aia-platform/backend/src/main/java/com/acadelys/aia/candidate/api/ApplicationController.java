package com.acadelys.aia.candidate.api;

import com.acadelys.aia.candidate.api.dto.ApplicationResponse;
import com.acadelys.aia.candidate.api.dto.CreateApplicationRequest;
import com.acadelys.aia.candidate.api.dto.JobApplicationCountResponse;
import com.acadelys.aia.candidate.api.dto.UpdateApplicationRequest;
import com.acadelys.aia.candidate.application.ApplicationService;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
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
 * Tenant-scoped application endpoints. "Add candidate to this job" is the
 * single creation path: it reuses or creates the global candidate by
 * normalized email and creates the application in one call. The org path
 * segment is validated by the organization context filter; CANDIDATE_*
 * permissions gate every method.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
@Tag(name = "Applications", description = "Candidate applications of the active organization")
public class ApplicationController {

    private final ApplicationService applicationService;

    public ApplicationController(ApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @PostMapping("/jobs/{jobId}/applications")
    @PreAuthorize("hasAuthority('CANDIDATE_MANAGE')")
    @Operation(summary = "Add a candidate to a job", description = "Creates the application and, "
            + "when the normalized email is unknown, the candidate record. A known email reuses "
            + "the existing candidate (no identity overwrite, no fuzzy merging). One application "
            + "per candidate and job.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Application created"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization"),
            @ApiResponse(responseCode = "409", description = "Candidate already applied or job archived"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public ResponseEntity<ApplicationResponse> create(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId, @Valid @RequestBody CreateApplicationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(applicationService.create(jobId, request));
    }

    @GetMapping("/jobs/{jobId}/applications")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "List a job's candidates", description = "Paginated applications of one "
            + "job with candidate identity and current invitation state. Filters: application "
            + "status, invitation state (ACTIVE, CONSUMED, EXPIRED, REVOKED, NONE), name/email "
            + "search. Sorting: createdAt, updatedAt, candidateName.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Application page"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization")})
    public PageResponse<ApplicationResponse> listByJob(
            @PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, 1–100") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "createdAt | updatedAt | candidateName")
            @RequestParam(defaultValue = "createdAt") String sort,
            @Parameter(description = "asc | desc") @RequestParam(defaultValue = "desc") String direction,
            @Parameter(description = "Optional application status filter")
            @RequestParam(required = false) ApplicationStatus status,
            @Parameter(description = "Current invitation state: ACTIVE | CONSUMED | EXPIRED | REVOKED | NONE")
            @RequestParam(required = false) String invitation,
            @Parameter(description = "Case-insensitive candidate name/email search")
            @RequestParam(required = false) String q) {
        return applicationService.listByJob(jobId, page, size, sort, direction, status, invitation, q);
    }

    @GetMapping("/applications/counts")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "Application counts per job", description = "Real application counts for "
            + "up to 100 jobs (workspace and list counters). Jobs without applications are absent "
            + "from the result.")
    @ApiResponses({@ApiResponse(responseCode = "200", description = "Counts")})
    public List<JobApplicationCountResponse> counts(@PathVariable("orgId") String orgId,
            @Parameter(description = "Job public ids") @RequestParam("jobIds") List<String> jobIds) {
        return applicationService.countByJobs(jobIds);
    }

    @GetMapping("/applications/{applicationId}")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "Get an application")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Application detail"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization")})
    public ApplicationResponse get(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return applicationService.get(applicationId);
    }

    @PatchMapping("/applications/{applicationId}")
    @PreAuthorize("hasAuthority('CANDIDATE_MANAGE')")
    @Operation(summary = "Change application status", description = "Recruiter transitions only: "
            + "WITHDRAWN (closes the application and revokes any active invitation) and APPLIED "
            + "(reopens a withdrawn application). INVITED/ACCEPTED are driven by the invitation "
            + "lifecycle and rejected here.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Status changed"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization"),
            @ApiResponse(responseCode = "409", description = "Illegal transition")})
    public ApplicationResponse changeStatus(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @Valid @RequestBody UpdateApplicationRequest request) {
        return applicationService.changeStatus(applicationId, request);
    }
}
