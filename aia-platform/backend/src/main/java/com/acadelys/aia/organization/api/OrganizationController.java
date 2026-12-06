package com.acadelys.aia.organization.api;

import com.acadelys.aia.organization.api.dto.OrganizationDtos.OrganizationResponse;
import com.acadelys.aia.organization.api.dto.OrganizationDtos.UpdateOrganizationRequest;
import com.acadelys.aia.organization.application.OrganizationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Organization settings. The {@code orgId} path segment is validated
 * against the caller's memberships by {@code OrganizationContextFilter}
 * before this controller runs; {@code @PreAuthorize} then checks the
 * ORGANIZATION_MANAGE permission granted by the caller's role.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
@Tag(name = "Organization", description = "Organization settings")
public class OrganizationController {

    private final OrganizationService organizationService;

    public OrganizationController(OrganizationService organizationService) {
        this.organizationService = organizationService;
    }

    @PatchMapping
    @PreAuthorize("hasAuthority('ORGANIZATION_MANAGE')")
    @Operation(summary = "Rename the organization",
            description = "Updates the display name only — the slug is immutable. "
                    + "Requires the ORGANIZATION_MANAGE permission.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Organization updated"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403",
                    description = "Not a member, or missing ORGANIZATION_MANAGE"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public OrganizationResponse update(@PathVariable("orgId") String orgId,
            @Valid @RequestBody UpdateOrganizationRequest request) {
        return organizationService.rename(request);
    }
}
