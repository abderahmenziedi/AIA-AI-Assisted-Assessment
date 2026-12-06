package com.acadelys.aia.scoring.api;

import com.acadelys.aia.scoring.api.dto.ScoreDtos;
import com.acadelys.aia.scoring.application.ApplicationScoreResolver;
import com.acadelys.aia.scoring.application.RubricEvaluationService;
import com.acadelys.aia.scoring.application.ScoreCalculationService;
import com.acadelys.aia.scoring.application.ScoreViewAssembler;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Recruiter scoring surface (P9) — tenant-scoped (the org path segment is
 * validated by the organization context filter) and RBAC-guarded with the
 * dedicated SCORE_* permissions. Every operation resolves application →
 * organization before touching any score data (§40).
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/applications/{applicationId}")
@Tag(name = "Scoring (recruiter)",
        description = "Deterministic, evidence-backed score results, manual rubric review, "
                + "recalculation and verdict override")
public class ScoreController {

    private final ScoreCalculationService calculationService;
    private final RubricEvaluationService rubricService;
    private final ScoreViewAssembler assembler;
    private final ApplicationScoreResolver resolver;

    public ScoreController(ScoreCalculationService calculationService,
            RubricEvaluationService rubricService, ScoreViewAssembler assembler,
            ApplicationScoreResolver resolver) {
        this.calculationService = calculationService;
        this.rubricService = rubricService;
        this.assembler = assembler;
        this.resolver = resolver;
    }

    @GetMapping("/score")
    @PreAuthorize("hasAuthority('SCORE_READ')")
    @Operation(summary = "Current score of an application",
            description = "The latest immutable score result with skills, per-question scores, "
                    + "penalties, override and full history. state = NOT_STARTED when no "
                    + "calculation exists yet.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Score state"),
            @ApiResponse(responseCode = "404", description = "Application or session not found")})
    public ScoreDtos.ScoreView score(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return assembler.scoreView(resolver.resolve(applicationId));
    }

    @PostMapping("/score")
    @PreAuthorize("hasAuthority('SCORE_CALCULATE')")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Calculate the first score",
            description = "Runs the deterministic engine over the frozen session evidence and "
                    + "persists one immutable result. 409 when the session is still live or a "
                    + "score already exists (use recalculation).")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Score calculated"),
            @ApiResponse(responseCode = "404", description = "Application or session not found"),
            @ApiResponse(responseCode = "409",
                    description = "Session not finished, or a score already exists")})
    public ScoreDtos.ScoreView calculate(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        calculationService.calculate(applicationId);
        return assembler.scoreView(resolver.resolve(applicationId));
    }

    @PostMapping("/score/recalculate")
    @PreAuthorize("hasAuthority('SCORE_RECALCULATE')")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Recalculate the score",
            description = "Same immutable evidence, the current scoring configuration and "
                    + "optional explicit penalties — creates a NEW immutable result; history "
                    + "is never rewritten.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "New score version created"),
            @ApiResponse(responseCode = "404", description = "Application or session not found"),
            @ApiResponse(responseCode = "409", description = "Session not finished"),
            @ApiResponse(responseCode = "422", description = "Invalid penalties")})
    public ScoreDtos.ScoreView recalculate(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @RequestBody(required = false) ScoreDtos.RecalculateRequest request) {
        calculationService.recalculate(applicationId, request);
        return assembler.scoreView(resolver.resolve(applicationId));
    }

    @GetMapping("/score/evidence")
    @PreAuthorize("hasAuthority('SCORE_READ')")
    @Operation(summary = "Evidence behind the current score",
            description = "Per-question drill-down: frozen answers, rule explanations, code-run "
                    + "outcomes, rubric templates and saved manual evaluations. Recruiter-only "
                    + "material — hidden-test bodies are never present anywhere.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Evidence detail"),
            @ApiResponse(responseCode = "404",
                    description = "Application, session or score not found")})
    public ScoreDtos.EvidenceView evidence(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return assembler.evidenceView(resolver.resolve(applicationId));
    }

    @PutMapping("/questions/{questionId}/manual-evaluation")
    @PreAuthorize("hasAuthority('SCORE_REVIEW')")
    @Operation(summary = "Submit a manual rubric evaluation",
            description = "Scores every rubric criterion of one manually-reviewable question "
                    + "(SYSTEM_DESIGN uses the configured rubric; QROC/CODE/DEBUG a single "
                    + "correctness criterion). Stored separately from automatic results and "
                    + "consumed by the next (re)calculation. Re-submitting replaces the "
                    + "evaluation; every save is audited.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Evaluation saved"),
            @ApiResponse(responseCode = "404", description = "Application or question not found"),
            @ApiResponse(responseCode = "409",
                    description = "Session not finished or question not reviewable"),
            @ApiResponse(responseCode = "422", description = "Invalid rubric submission")})
    public ScoreDtos.RubricEvaluationView evaluate(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @PathVariable("questionId") String questionId,
            @RequestBody ScoreDtos.ManualEvaluationRequest request) {
        return assembler.toRubricView(rubricService.submit(applicationId, questionId, request));
    }

    @PostMapping("/score/override")
    @PreAuthorize("hasAuthority('SCORE_OVERRIDE')")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Override the current verdict",
            description = "Records an explicit recruiter verdict override with a mandatory "
                    + "reason. The original result stays untouched; at most one override per "
                    + "result; always displayed as a manual override.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Override recorded"),
            @ApiResponse(responseCode = "404", description = "Application or score not found"),
            @ApiResponse(responseCode = "409", description = "Result already overridden"),
            @ApiResponse(responseCode = "422", description = "Missing reason or bad verdict")})
    public ScoreDtos.ScoreView override(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @RequestBody ScoreDtos.OverrideRequest request) {
        calculationService.override(applicationId, request);
        return assembler.scoreView(resolver.resolve(applicationId));
    }
}
