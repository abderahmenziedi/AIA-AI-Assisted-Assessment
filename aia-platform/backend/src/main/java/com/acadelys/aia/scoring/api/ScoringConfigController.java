package com.acadelys.aia.scoring.api;

import com.acadelys.aia.scoring.api.dto.ScoreDtos;
import com.acadelys.aia.scoring.application.ScoringConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Versioned scoring configuration of a job (P9 §7/§16). Saving creates the
 * next immutable version — existing score results embed their own snapshot
 * and are never affected.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/jobs/{jobId}/scoring-config")
@Tag(name = "Scoring configuration (recruiter)",
        description = "Versioned skill weights, verdict thresholds, rubric and default points")
public class ScoringConfigController {

    private final ScoringConfigService configService;

    public ScoringConfigController(ScoringConfigService configService) {
        this.configService = configService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCORE_READ')")
    @Operation(summary = "Effective scoring configuration of a job",
            description = "The latest configuration version merged with the built-in defaults. "
                    + "versionNo = 0 means nothing has been configured yet.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Effective configuration"),
            @ApiResponse(responseCode = "404", description = "Job not found")})
    public ScoreDtos.ScoringConfigView get(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId) {
        return configService.view(jobId);
    }

    @PutMapping
    @PreAuthorize("hasAuthority('SCORE_CALCULATE')")
    @Operation(summary = "Save the next scoring configuration version",
            description = "Validates and appends a new configuration version (weights >= 0 with "
                    + "a positive total, 0 <= maybe < hire <= 100, well-formed rubric). "
                    + "Historical versions and existing score results never change.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "New version created"),
            @ApiResponse(responseCode = "404", description = "Job not found"),
            @ApiResponse(responseCode = "422", description = "Invalid configuration")})
    public ScoreDtos.ScoringConfigView update(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId,
            @RequestBody ScoreDtos.ScoringConfigUpdateRequest request) {
        return configService.update(jobId, request);
    }
}
