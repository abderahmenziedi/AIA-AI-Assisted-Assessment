package com.acadelys.aia.integrity.api;

import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.security.Permission;
import com.acadelys.aia.integrity.application.IntegrityReviewService;
import com.acadelys.aia.integrity.application.IntegrityRuleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Recruiter-facing integrity endpoints: per-session integrity summary in the
 * application workspace and alert review workflow. All operations require the
 * INTEGRITY_REVIEW permission in the addressed organization.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
@Tag(name = "Integrity review",
        description = "Fraud-signal alerts and per-session integrity summaries for recruiters")
public class IntegrityReviewController {

    private final IntegrityReviewService reviewService;
    private final IntegrityRuleService ruleService;
    private final CurrentContext currentContext;

    public IntegrityReviewController(IntegrityReviewService reviewService,
            IntegrityRuleService ruleService, CurrentContext currentContext) {
        this.reviewService = reviewService;
        this.ruleService = ruleService;
        this.currentContext = currentContext;
    }

    @GetMapping("/applications/{applicationId}/integrity")
    @PreAuthorize("hasAuthority('INTEGRITY_REVIEW')")
    @Operation(summary = "Session integrity summary",
            description = "Open/dismissed/confirmed alert counts, risk level and the "
                    + "alert list for one application's assessment session. "
                    + "Decision-support evidence only; scores are never altered.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Integrity summary"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization"),
            @ApiResponse(responseCode = "409", description = "No assessment session for this application")})
    public IntegrityDtos.SessionIntegrityView integrity(
            @PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return reviewService.sessionIntegrity(currentContext.requireOrganization().orgId(),
                applicationId);
    }

    @PostMapping("/integrity-alerts/{alertId}/resolve")
    @PreAuthorize("hasAuthority('INTEGRITY_REVIEW')")
    @Operation(summary = "Resolve an integrity alert",
            description = "Dismiss or confirm one alert. The decision, reviewer and notes "
                    + "are recorded for audit.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Resolved alert"),
            @ApiResponse(responseCode = "400", description = "Invalid decision"),
            @ApiResponse(responseCode = "404", description = "No such alert in this organization"),
            @ApiResponse(responseCode = "409", description = "Alert already resolved")})
    public IntegrityDtos.AlertView resolve(@PathVariable("orgId") String orgId,
            @PathVariable("alertId") String alertId,
            @Valid @RequestBody IntegrityDtos.AlertResolutionRequest request) {
        var user = currentContext.requireUser();
        return reviewService.resolve(currentContext.requireOrganization().orgId(), alertId,
                request.decision(), user.id(), request.notes());
    }
}
