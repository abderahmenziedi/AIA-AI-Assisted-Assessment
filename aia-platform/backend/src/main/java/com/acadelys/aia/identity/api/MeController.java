package com.acadelys.aia.identity.api;

import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.identity.api.dto.MeResponse;
import com.acadelys.aia.identity.application.MeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Current authenticated user.
 */
@RestController
@RequestMapping("/api/v1/me")
@Tag(name = "Current user", description = "Authenticated-user profile and memberships")
public class MeController {

    private final MeService meService;
    private final CurrentContext currentContext;

    public MeController(MeService meService, CurrentContext currentContext) {
        this.meService = meService;
        this.currentContext = currentContext;
    }

    @GetMapping
    @Operation(summary = "Get the current user",
            description = "Returns the authenticated user's profile and ACTIVE organization memberships. "
                    + "Never includes credentials or token material.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Current user"),
            @ApiResponse(responseCode = "401", description = "Not authenticated")})
    public MeResponse me() {
        MeService.CurrentUser current = meService.currentUser(currentContext.requireUser());
        return new MeResponse(
                current.user().getPublicId(),
                current.user().getEmail(),
                current.user().getFullName(),
                current.user().getStatus().name(),
                current.memberships().stream()
                        .map(membership -> new MeResponse.OrganizationSummary(
                                membership.orgPublicId(), membership.orgName(), membership.roleName()))
                        .toList());
    }
}
