package com.acadelys.aia.execution.api;

import com.acadelys.aia.execution.api.dto.CodeRunDtos.RunListResponse;
import com.acadelys.aia.execution.api.dto.CodeRunDtos.RunRequest;
import com.acadelys.aia.execution.api.dto.CodeRunDtos.RunView;
import com.acadelys.aia.execution.application.CodeRunService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * PUBLIC candidate code execution — same credential model as the session
 * runtime: possession of the consumed invitation token IS the credential
 * (allowlisted under {@code /api/v1/candidate/sessions/**}). Every request
 * re-resolves token → session → step → question server-side; the runner
 * itself never makes authorization decisions.
 */
@RestController
@RequestMapping("/api/v1/candidate/sessions/{token}/steps/{stepOrder}/code-runs")
@Tag(name = "Candidate — Code execution (public)",
        description = "Token-authenticated code runs against the pinned code task of the "
                + "running step; results are asynchronous and candidate-safe")
public class CandidateCodeRunController {

    private final CodeRunService codeRunService;

    public CandidateCodeRunController(CodeRunService codeRunService) {
        this.codeRunService = codeRunService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @SecurityRequirements
    @Operation(summary = "Run code (public, asynchronous)",
            description = "Saves the submitted source as the current answer (same idempotent "
                    + "upsert as autosave), then enqueues one sandboxed execution against the "
                    + "server-side test bundle. Returns 202 with the QUEUED run to poll. "
                    + "Policy: one in-flight run per question, a cooldown between runs and a "
                    + "bounded run budget.")
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Run queued"),
            @ApiResponse(responseCode = "404", description = "Question not part of the step"),
            @ApiResponse(responseCode = "409", description = "Step not active, run in progress "
                    + "or run budget exhausted"),
            @ApiResponse(responseCode = "410", description = "Step or session time over"),
            @ApiResponse(responseCode = "422", description = "Language not offered or source "
                    + "invalid"),
            @ApiResponse(responseCode = "429", description = "Run cooldown"),
            @ApiResponse(responseCode = "503", description = "Execution temporarily "
                    + "unavailable")})
    public RunView run(@PathVariable("token") String token,
            @PathVariable("stepOrder") int stepOrder,
            @Valid @RequestBody RunRequest request) {
        return codeRunService.requestRun(token, stepOrder, request);
    }

    @GetMapping("/{runId}")
    @SecurityRequirements
    @Operation(summary = "Poll one run (public)",
            description = "Current state of one run of the candidate's own step: status, "
                    + "compile output, visible test results and aggregate hidden-test counts. "
                    + "Hidden test content is never exposed.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Run state"),
            @ApiResponse(responseCode = "404", description = "Run not found for this step")})
    public RunView getRun(@PathVariable("token") String token,
            @PathVariable("stepOrder") int stepOrder,
            @PathVariable("runId") String runId) {
        return codeRunService.getRun(token, stepOrder, runId);
    }

    @GetMapping
    @SecurityRequirements
    @Operation(summary = "Run history of one question (public)",
            description = "The most recent runs of one question of the candidate's own step, "
                    + "newest first, with the remaining run budget.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Run history"),
            @ApiResponse(responseCode = "404", description = "Question not part of the step")})
    public RunListResponse listRuns(@PathVariable("token") String token,
            @PathVariable("stepOrder") int stepOrder,
            @RequestParam("questionId") String questionId) {
        return codeRunService.listRuns(token, stepOrder, questionId);
    }
}
