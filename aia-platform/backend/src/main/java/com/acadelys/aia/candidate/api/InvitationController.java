package com.acadelys.aia.candidate.api;

import com.acadelys.aia.candidate.api.dto.CreateInvitationRequest;
import com.acadelys.aia.candidate.api.dto.InvitationResponse;
import com.acadelys.aia.candidate.application.InvitationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Recruiter-side invitation lifecycle. The invitation URL (carrying the
 * raw token) appears exactly once: in the direct response of create and
 * resend. Every other read returns metadata only — the token is never
 * stored, so it can never be shown again.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
@Tag(name = "Invitations", description = "Assessment invitations of the active organization")
public class InvitationController {

    private final InvitationService invitationService;

    public InvitationController(InvitationService invitationService) {
        this.invitationService = invitationService;
    }

    @PostMapping("/applications/{applicationId}/invitations")
    @PreAuthorize("hasAuthority('CANDIDATE_MANAGE')")
    @Operation(summary = "Invite a candidate", description = "Issues a single-use, time-limited "
            + "invitation token for the application and dispatches it through the notification "
            + "port. The response carries the invitation URL — the only time the raw token is "
            + "ever visible. Fails when an active invitation already exists (use resend).")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Invitation created"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization"),
            @ApiResponse(responseCode = "409", description = "Active invitation exists or "
                    + "application is withdrawn/accepted"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public ResponseEntity<InvitationResponse> create(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @Valid @RequestBody(required = false) CreateInvitationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(invitationService.create(applicationId, orDefault(request)));
    }

    @GetMapping("/applications/{applicationId}/invitations")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "List an application's invitations", description = "Full invitation "
            + "history, newest first. Token material is never included.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Invitation list"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization")})
    public List<InvitationResponse> list(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return invitationService.listByApplication(applicationId);
    }

    @PostMapping("/invitations/{invitationId}/resend")
    @PreAuthorize("hasAuthority('CANDIDATE_MANAGE')")
    @Operation(summary = "Resend an invitation", description = "Policy A: the previous invitation "
            + "is revoked (or finalized as expired) and a fresh token is issued, so at most one "
            + "link is ever live. Rate limited per recruiter account.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Replacement invitation created"),
            @ApiResponse(responseCode = "404", description = "No such invitation in this organization"),
            @ApiResponse(responseCode = "409", description = "A newer invitation already exists or "
                    + "the application is withdrawn/accepted"),
            @ApiResponse(responseCode = "429", description = "Resend rate limit hit")})
    public ResponseEntity<InvitationResponse> resend(@PathVariable("orgId") String orgId,
            @PathVariable("invitationId") String invitationId,
            @Valid @RequestBody(required = false) CreateInvitationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(invitationService.resend(invitationId, orDefault(request)));
    }

    @PostMapping("/invitations/{invitationId}/revoke")
    @PreAuthorize("hasAuthority('CANDIDATE_MANAGE')")
    @Operation(summary = "Revoke an invitation", description = "The token becomes unusable "
            + "immediately and permanently; the application returns to APPLIED.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Invitation revoked"),
            @ApiResponse(responseCode = "404", description = "No such invitation in this organization"),
            @ApiResponse(responseCode = "409", description = "Invitation is not active")})
    public InvitationResponse revoke(@PathVariable("orgId") String orgId,
            @PathVariable("invitationId") String invitationId) {
        return invitationService.revoke(invitationId);
    }

    private static CreateInvitationRequest orDefault(CreateInvitationRequest request) {
        return request == null ? new CreateInvitationRequest(null) : request;
    }
}
