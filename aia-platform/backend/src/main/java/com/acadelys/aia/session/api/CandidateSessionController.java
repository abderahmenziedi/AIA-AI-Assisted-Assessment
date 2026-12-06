package com.acadelys.aia.session.api;

import com.acadelys.aia.common.web.ClientIpResolver;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.RuntimeState;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.SaveAnswerRequest;
import com.acadelys.aia.session.api.dto.SessionRuntimeDtos.SaveAnswerResponse;
import com.acadelys.aia.session.application.SessionRuntimeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * PUBLIC candidate assessment runtime — no JWT: possession of the
 * consumed invitation token IS the credential, resolved by SHA-256 hash
 * on every call (same model as the P6 invitation surface, explicitly
 * allowlisted in {@code SecurityConfig}). Steps are addressed by their
 * 1-based order and questions by their public ULID; no internal id is
 * ever exposed. The backend is the only timer authority.
 */
@RestController
@RequestMapping("/api/v1/candidate/sessions")
@Tag(name = "Candidate — Assessment runtime (public)",
        description = "Token-authenticated assessment session runtime: the consumed invitation "
                + "token is the credential")
public class CandidateSessionController {

    private final SessionRuntimeService runtimeService;
    private final ClientIpResolver clientIpResolver;

    public CandidateSessionController(SessionRuntimeService runtimeService,
            ClientIpResolver clientIpResolver) {
        this.runtimeService = runtimeService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping("/{token}")
    @SecurityRequirements
    @Operation(summary = "Resolve the assessment session (public)",
            description = "Full runtime state: progress, server-side timers and — while a step "
                    + "runs — its questions with the candidate's saved answers. Restores the "
                    + "assessment after a reload without resetting timers or answers. Rate "
                    + "limited per IP.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Runtime state"),
            @ApiResponse(responseCode = "404", description = "That assessment is not available"),
            @ApiResponse(responseCode = "409", description = "Invitation not accepted yet or "
                    + "assessment not configured"),
            @ApiResponse(responseCode = "410", description = "Invitation revoked or application "
                    + "withdrawn"),
            @ApiResponse(responseCode = "429", description = "Rate limit hit")})
    public RuntimeState state(@PathVariable("token") String token, HttpServletRequest request) {
        return runtimeService.state(token, clientIpResolver.resolve(request));
    }

    @PostMapping("/{token}/start")
    @SecurityRequirements
    @Operation(summary = "Start the assessment (public)",
            description = "READY → IN_PROGRESS: establishes the authoritative session deadline "
                    + "from the configured step durations and unlocks the first step. Idempotent "
                    + "— a retry returns the current state.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Assessment running"),
            @ApiResponse(responseCode = "409", description = "Already completed"),
            @ApiResponse(responseCode = "410", description = "Deadline passed")})
    public RuntimeState start(@PathVariable("token") String token) {
        return runtimeService.start(token);
    }

    @PostMapping("/{token}/steps/{stepOrder}/start")
    @SecurityRequirements
    @Operation(summary = "Enter a step (public)",
            description = "AVAILABLE → IN_PROGRESS: the step timer starts server-side and the "
                    + "step's questions become visible. Locked future steps are rejected — "
                    + "strict sequential progression. Idempotent.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Step running"),
            @ApiResponse(responseCode = "409", description = "Step locked / not reachable"),
            @ApiResponse(responseCode = "410", description = "Step or session time over")})
    public RuntimeState startStep(@PathVariable("token") String token,
            @PathVariable("stepOrder") int stepOrder) {
        return runtimeService.startStep(token, stepOrder);
    }

    @PutMapping("/{token}/steps/{stepOrder}/answers/{questionId}")
    @SecurityRequirements
    @Operation(summary = "Autosave an answer (public)",
            description = "Idempotent upsert of the current answer for one question of the "
                    + "running step. The payload is validated against the pinned question "
                    + "version; the response echoes the server version. Rejected once the step "
                    + "is submitted, expired or locked.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Answer saved"),
            @ApiResponse(responseCode = "404", description = "Question not part of the step"),
            @ApiResponse(responseCode = "409", description = "Step not active"),
            @ApiResponse(responseCode = "410", description = "Step or session time over"),
            @ApiResponse(responseCode = "422", description = "Invalid answer payload")})
    public SaveAnswerResponse saveAnswer(@PathVariable("token") String token,
            @PathVariable("stepOrder") int stepOrder,
            @PathVariable("questionId") String questionId,
            @RequestBody SaveAnswerRequest request) {
        return runtimeService.saveAnswer(token, stepOrder, questionId, request.payload());
    }

    @PostMapping("/{token}/steps/{stepOrder}/submit")
    @SecurityRequirements
    @Operation(summary = "Submit a step (public)",
            description = "Freezes the step's answers, unlocks the next step — or completes the "
                    + "whole assessment after the final step. Idempotent — resubmitting a "
                    + "completed step returns the current state.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Step submitted"),
            @ApiResponse(responseCode = "409", description = "Step locked or not started"),
            @ApiResponse(responseCode = "410", description = "Step or session time over")})
    public RuntimeState submitStep(@PathVariable("token") String token,
            @PathVariable("stepOrder") int stepOrder) {
        return runtimeService.submitStep(token, stepOrder);
    }

    @PostMapping("/{token}/complete")
    @SecurityRequirements
    @Operation(summary = "Complete the assessment (public)",
            description = "Retry-safe completion: a no-op when the session is already COMPLETED. "
                    + "Only valid once every step is finished — the normal flow completes the "
                    + "session inside the last step's submit.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Assessment completed"),
            @ApiResponse(responseCode = "409", description = "Steps remaining"),
            @ApiResponse(responseCode = "410", description = "Deadline passed")})
    public RuntimeState complete(@PathVariable("token") String token) {
        return runtimeService.complete(token);
    }
}
