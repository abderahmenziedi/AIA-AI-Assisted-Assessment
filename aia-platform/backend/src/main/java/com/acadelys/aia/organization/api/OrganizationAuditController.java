package com.acadelys.aia.organization.api;

import com.acadelys.aia.organization.application.AuditTrailQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Audit trail of the active organization, served to the admin console. The
 * {@code orgId} path segment is validated against the caller's memberships
 * before this controller runs; {@code @PreAuthorize} then requires AUDIT_READ,
 * which the OWNER and ADMIN roles hold.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/audit-logs")
@Tag(name = "Audit trail", description = "Append-only trail of security-relevant actions")
public class OrganizationAuditController {

    private final AuditTrailQueryService auditTrailQueryService;

    public OrganizationAuditController(AuditTrailQueryService auditTrailQueryService) {
        this.auditTrailQueryService = auditTrailQueryService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('AUDIT_READ')")
    @Operation(summary = "Recent audit entries",
            description = "Newest first, 1 to 200 entries (default 50). Requires an ACTIVE membership "
                    + "in the addressed organization and the AUDIT_READ permission.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Audit entries"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403", description = "Not a member, or missing AUDIT_READ")})
    public List<AuditTrailQueryService.AuditEntryView> list(@PathVariable("orgId") String orgId,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        return auditTrailQueryService.recentEntries(limit);
    }
}
