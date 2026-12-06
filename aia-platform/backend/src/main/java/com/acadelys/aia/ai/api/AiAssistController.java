package com.acadelys.aia.ai.api;

import com.acadelys.aia.ai.api.dto.AiDtos;
import com.acadelys.aia.ai.application.AiSummaryService;
import com.acadelys.aia.ai.application.QrocAssistService;
import com.acadelys.aia.ai.infrastructure.LlmProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI assistance endpoints (phase P12). An OPTIONAL interpretation layer over
 * the deterministic pipeline: structured candidate summaries and advisory
 * QROC review suggestions. Every response carries provenance and is labeled
 * AI-generated; failures degrade gracefully (503 AI_DISABLED/AI_UNAVAILABLE,
 * 502 AI_OUTPUT_INVALID) without ever affecting deterministic data.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
@Tag(name = "AI assistance",
        description = "Optional, audited AI interpretation aids over deterministic results")
public class AiAssistController {

    private final LlmProperties llmProperties;
    private final AiSummaryService summaryService;
    private final QrocAssistService qrocAssistService;

    public AiAssistController(LlmProperties llmProperties, AiSummaryService summaryService,
            QrocAssistService qrocAssistService) {
        this.llmProperties = llmProperties;
        this.summaryService = summaryService;
        this.qrocAssistService = qrocAssistService;
    }

    @GetMapping("/ai/status")
    @PreAuthorize("hasAuthority('AI_ASSIST_USE')")
    @Operation(summary = "AI assistance status", description = "Whether the AI layer is "
            + "usable and which model serves it. The API key is never exposed.")
    @ApiResponse(responseCode = "200", description = "Status")
    public AiDtos.AiStatusView status(@PathVariable("orgId") String orgId) {
        return new AiDtos.AiStatusView(llmProperties.usable(), llmProperties.model());
    }

    @PostMapping("/applications/{applicationId}/ai-summary")
    @PreAuthorize("hasAuthority('AI_ASSIST_USE')")
    @Operation(summary = "AI-assisted candidate summary", description = "Structured reading "
            + "aid (strengths, weaknesses, attention areas, narrative) generated from the "
            + "application's PERSISTED deterministic results only. Numbers come from the "
            + "deterministic engine, never from the model. Advisory, labeled, audited.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "AI-assisted summary"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization"),
            @ApiResponse(responseCode = "409", description = "No deterministic results to summarize"),
            @ApiResponse(responseCode = "429", description = "Per-user AI rate limit reached"),
            @ApiResponse(responseCode = "502", description = "AI output failed validation"),
            @ApiResponse(responseCode = "503", description = "AI assistance disabled or unavailable")})
    public AiDtos.AiSummaryView summary(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return summaryService.summary(applicationId);
    }

    @PostMapping("/applications/{applicationId}/ai-qroc-assist/{questionId}")
    @PreAuthorize("hasAuthority('AI_ASSIST_USE')")
    @Operation(summary = "AI-assisted QROC review suggestion", description = "Advisory "
            + "semantic suggestion for one free-text answer awaiting manual review. The "
            + "deterministic matcher remains authoritative: the suggestion never changes "
            + "the score and an uncertain answer stays MANUAL_REVIEW_REQUIRED.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "AI-assisted suggestion"),
            @ApiResponse(responseCode = "404", description = "No such application/question in this organization"),
            @ApiResponse(responseCode = "409", description = "Not a QROC answer awaiting manual review"),
            @ApiResponse(responseCode = "429", description = "Per-user AI rate limit reached"),
            @ApiResponse(responseCode = "502", description = "AI output failed validation"),
            @ApiResponse(responseCode = "503", description = "AI assistance disabled or unavailable")})
    public AiDtos.QrocAssistView qrocAssist(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @PathVariable("questionId") String questionId) {
        return qrocAssistService.assist(applicationId, questionId);
    }
}
