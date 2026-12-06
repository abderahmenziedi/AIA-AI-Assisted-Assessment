package com.acadelys.aia.candidate.api;

import com.acadelys.aia.candidate.api.dto.AcceptInvitationResponse;
import com.acadelys.aia.candidate.api.dto.InvitationPublicResponse;
import com.acadelys.aia.candidate.application.InvitationService;
import com.acadelys.aia.common.web.ClientIpResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * PUBLIC candidate-facing invitation endpoints — no JWT, no session: the
 * possession of the raw single-use token IS the credential (architecture
 * doc §18). Both endpoints are rate limited per client IP and never reveal
 * whether an unknown token ever existed. Explicitly allowlisted in
 * {@code SecurityConfig}.
 */
@RestController
@RequestMapping("/api/v1/candidate/invitations")
@Tag(name = "Candidate — Invitations (public)",
        description = "Unauthenticated candidate entry: the invitation token is the credential")
public class PublicInvitationController {

    private final InvitationService invitationService;
    private final ClientIpResolver clientIpResolver;

    public PublicInvitationController(InvitationService invitationService,
            ClientIpResolver clientIpResolver) {
        this.invitationService = invitationService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping("/{token}")
    @SecurityRequirements
    @Operation(summary = "Resolve an invitation (public)", description = "Returns the safe "
            + "invitation summary: inviting organization, role, invitee name, deadline and — "
            + "while the invitation is active — the assessment preview (step count, duration). "
            + "Never returns questions, scoring data or internal ids. Unknown tokens are 404 "
            + "without existence hints. Rate limited per IP.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Invitation summary "
                    + "(status may be EXPIRED/REVOKED/CONSUMED)"),
            @ApiResponse(responseCode = "404", description = "That invitation is not available"),
            @ApiResponse(responseCode = "429", description = "Rate limit hit")})
    public InvitationPublicResponse resolve(@PathVariable("token") String token,
            HttpServletRequest request) {
        return invitationService.resolvePublic(token, clientIpResolver.resolve(request));
    }

    @PostMapping("/{token}/accept")
    @SecurityRequirements
    @Operation(summary = "Accept an invitation (public)", description = "Atomic single-use "
            + "consumption of the token: the application becomes ACCEPTED and the candidate is "
            + "ready for the future assessment session. No account or password is created. "
            + "Expired, revoked and already-used tokens fail with specific 410 codes. Rate "
            + "limited per IP.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Invitation accepted"),
            @ApiResponse(responseCode = "404", description = "That invitation is not available"),
            @ApiResponse(responseCode = "410", description = "Expired, revoked or already used"),
            @ApiResponse(responseCode = "429", description = "Rate limit hit")})
    public AcceptInvitationResponse accept(@PathVariable("token") String token,
            HttpServletRequest request) {
        return invitationService.accept(token, clientIpResolver.resolve(request));
    }
}
