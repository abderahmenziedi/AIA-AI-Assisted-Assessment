package com.acadelys.aia.organization.api;

import com.acadelys.aia.organization.application.MemberQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Organization member listing — the first organization-scoped, permission-
 * protected endpoint. The {@code orgId} path segment is validated against
 * the caller's memberships by {@code OrganizationContextFilter} before this
 * controller runs; {@code @PreAuthorize} then checks the MEMBER_READ
 * permission granted by the caller's role in that organization.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/members")
@Tag(name = "Organization members", description = "Members of the active organization")
public class OrganizationMembersController {

    private final MemberQueryService memberQueryService;

    public OrganizationMembersController(MemberQueryService memberQueryService) {
        this.memberQueryService = memberQueryService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('MEMBER_READ')")
    @Operation(summary = "List members of an organization",
            description = "Requires an ACTIVE membership in the addressed organization and the MEMBER_READ "
                    + "permission. Non-members receive 403 regardless of whether the organization exists.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Member list"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403", description = "Not a member, or missing MEMBER_READ")})
    public List<MemberQueryService.MemberView> listMembers(@PathVariable("orgId") String orgId) {
        return memberQueryService.listMembersOfActiveOrganization();
    }
}
