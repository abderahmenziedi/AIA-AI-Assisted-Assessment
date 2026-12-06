package com.acadelys.aia.candidate.api;

import com.acadelys.aia.candidate.api.dto.CandidateDetailResponse;
import com.acadelys.aia.candidate.api.dto.CandidateStatsResponse;
import com.acadelys.aia.candidate.api.dto.CandidateSummaryResponse;
import com.acadelys.aia.candidate.application.CandidateService;
import com.acadelys.aia.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tenant-scoped candidate reads. Candidates are global identity records,
 * but this controller only ever exposes the ones visible to the addressed
 * organization (= with at least one application there). Creation happens
 * through the job application endpoint — a candidate without an
 * application would be invisible to every organization by design.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/candidates")
@Tag(name = "Candidates", description = "Candidates visible to the active organization")
public class CandidateController {

    private final CandidateService candidateService;

    public CandidateController(CandidateService candidateService) {
        this.candidateService = candidateService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "List candidates", description = "Paginated, searchable list of the "
            + "candidates having at least one application in this organization. Sorting is "
            + "restricted to createdAt, fullName and email.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Candidate page"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing CANDIDATE_READ")})
    public PageResponse<CandidateSummaryResponse> list(
            @PathVariable("orgId") String orgId,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, 1–100") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "createdAt | fullName | email")
            @RequestParam(defaultValue = "createdAt") String sort,
            @Parameter(description = "asc | desc") @RequestParam(defaultValue = "desc") String direction,
            @Parameter(description = "Case-insensitive name/email search")
            @RequestParam(required = false) String q) {
        return candidateService.list(page, size, sort, direction, q);
    }

    @GetMapping("/stats")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "Candidate funnel stats", description = "Real tenant-scoped counters for "
            + "the recruiter overview: visible candidates, live invitations, accepted applications.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Stats"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing CANDIDATE_READ")})
    public CandidateStatsResponse stats(@PathVariable("orgId") String orgId) {
        return candidateService.stats();
    }

    @GetMapping("/{candidateId}")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "Get a candidate", description = "Identity plus every application inside "
            + "this organization. 404 when the candidate has no application here — foreign-tenant "
            + "candidates are indistinguishable from nonexistent ones.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Candidate detail"),
            @ApiResponse(responseCode = "404", description = "No such candidate in this organization")})
    public CandidateDetailResponse get(@PathVariable("orgId") String orgId,
            @PathVariable("candidateId") String candidateId) {
        return candidateService.get(candidateId);
    }
}
