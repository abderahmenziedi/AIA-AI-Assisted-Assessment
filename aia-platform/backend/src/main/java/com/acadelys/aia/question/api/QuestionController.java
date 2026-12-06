package com.acadelys.aia.question.api;

import com.acadelys.aia.ai.application.QuestionVariantService;
import com.acadelys.aia.ai.api.dto.AiDtos;
import com.acadelys.aia.common.web.PageResponse;
import com.acadelys.aia.question.api.dto.QuestionDtos.CreateQuestionRequest;
import com.acadelys.aia.question.api.dto.QuestionDtos.QuestionDetailResponse;
import com.acadelys.aia.question.api.dto.QuestionDtos.QuestionSummaryResponse;
import com.acadelys.aia.question.api.dto.QuestionDtos.UpdateQuestionRequest;
import com.acadelys.aia.question.api.dto.QuestionDtos.UpdateVersionRequest;
import com.acadelys.aia.question.api.dto.QuestionDtos.VersionSummaryView;
import com.acadelys.aia.question.api.dto.QuestionDtos.VersionView;
import com.acadelys.aia.question.application.QuestionService;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tenant-scoped question bank endpoints (recruiter/interviewer facing —
 * responses include answer keys; future candidate APIs will use separate
 * key-free DTOs). The {@code orgId} path segment is validated by the
 * organization context filter; method security checks QUESTION_* rights.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/questions")
@Tag(name = "Questions", description = "Versioned question bank of the active organization")
public class QuestionController {

    private final QuestionService questionService;
    private final QuestionVariantService variantService;

    public QuestionController(QuestionService questionService,
            QuestionVariantService variantService) {
        this.questionService = questionService;
        this.variantService = variantService;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Create a question", description = "Creates the question head and draft "
            + "version 1 with the submitted content. The type is fixed for the question's lifetime.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Question created"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing QUESTION_MANAGE"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public ResponseEntity<QuestionDetailResponse> create(@PathVariable("orgId") String orgId,
            @Valid @RequestBody CreateQuestionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(questionService.create(request));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('QUESTION_READ')")
    @Operation(summary = "Search the question bank", description = "Paginated bank search: text "
            + "matches the latest version title; type/difficulty/skill/tag/lifecycle are exact "
            + "filters. Archived questions are hidden unless status=ARCHIVED is requested.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Question page"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing QUESTION_READ")})
    public PageResponse<QuestionSummaryResponse> list(
            @PathVariable("orgId") String orgId,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, 1–100") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "createdAt | updatedAt")
            @RequestParam(defaultValue = "updatedAt") String sort,
            @Parameter(description = "asc | desc") @RequestParam(defaultValue = "desc") String direction,
            @Parameter(description = "Question type filter") @RequestParam(required = false) QuestionType type,
            @Parameter(description = "Lifecycle filter: DRAFT | ACTIVE | ARCHIVED")
            @RequestParam(required = false) Question.Lifecycle status,
            @Parameter(description = "Case-insensitive title search") @RequestParam(required = false) String q,
            @Parameter(description = "Difficulty 1–4") @RequestParam(required = false) Integer difficulty,
            @Parameter(description = "Skill public id filter") @RequestParam(required = false) String skillId,
            @Parameter(description = "Normalized tag filter") @RequestParam(required = false) String tag) {
        return questionService.list(page, size, sort, direction, type, status, q, difficulty,
                skillId, tag);
    }

    @GetMapping("/{questionId}")
    @PreAuthorize("hasAuthority('QUESTION_READ')")
    @Operation(summary = "Get a question", description = "Head metadata, version history and the "
            + "full draft/current published content.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Question detail"),
            @ApiResponse(responseCode = "404", description = "No such question in this organization")})
    public QuestionDetailResponse get(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId) {
        return questionService.get(questionId);
    }

    @PatchMapping("/{questionId}")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Update head metadata", description = "Anti-cheat level and tags only — "
            + "content changes go through the version endpoints.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Question updated"),
            @ApiResponse(responseCode = "404", description = "No such question"),
            @ApiResponse(responseCode = "409", description = "Question is archived")})
    public QuestionDetailResponse update(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId,
            @Valid @RequestBody UpdateQuestionRequest request) {
        return questionService.updateHead(questionId, request);
    }

    @PostMapping("/{questionId}/publish")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Publish the current draft", description = "Convenience shortcut for "
            + "publishing the question's draft version (see the version publish endpoint).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Draft published"),
            @ApiResponse(responseCode = "404", description = "No draft version exists"),
            @ApiResponse(responseCode = "409", description = "Archived question or concurrent publish"),
            @ApiResponse(responseCode = "422", description = "Content not publishable")})
    public QuestionDetailResponse publish(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId) {
        return questionService.publish(questionId);
    }

    @PostMapping("/{questionId}/archive")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Archive a question", description = "Archived questions cannot be newly "
            + "attached to pipelines; existing pinned references and history stay readable. "
            + "There is no delete path — history is evidence.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Question archived"),
            @ApiResponse(responseCode = "409", description = "Already archived")})
    public QuestionDetailResponse archive(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId) {
        return questionService.archive(questionId);
    }

    @PostMapping("/{questionId}/restore")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Restore an archived question")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Question restored"),
            @ApiResponse(responseCode = "409", description = "Question is not archived")})
    public QuestionDetailResponse restore(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId) {
        return questionService.restore(questionId);
    }

    // ------------------------------------------------------------------
    // Versions
    // ------------------------------------------------------------------

    @PostMapping("/{questionId}/versions")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Create the next draft version", description = "Copies the latest "
            + "version's content into a new DRAFT. Only one draft can exist at a time (409).")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Draft version created"),
            @ApiResponse(responseCode = "404", description = "No such question"),
            @ApiResponse(responseCode = "409", description = "A draft already exists or question archived")})
    public ResponseEntity<QuestionDetailResponse> createVersion(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(questionService.createVersion(questionId));
    }

    @PostMapping("/{questionId}/variants")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE') and hasAuthority('AI_ASSIST_USE')")
    @Operation(summary = "Generate an AI variant of a question", description = "Asks the "
            + "model for ONE new question of the same type (same skills, regenerated "
            + "content) and persists it as a brand-new DRAFT head linked to this question "
            + "via variant_of. The variant is a standalone question afterwards — review, "
            + "edit and publish like any hand-written draft. The source never changes.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Variant created as linked draft"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing QUESTION_MANAGE/AI_ASSIST_USE"),
            @ApiResponse(responseCode = "404", description = "No such question in this organization"),
            @ApiResponse(responseCode = "409", description = "Question archived or has no usable content"),
            @ApiResponse(responseCode = "429", description = "Per-user AI rate limit reached"),
            @ApiResponse(responseCode = "502", description = "AI output failed validation"),
            @ApiResponse(responseCode = "503", description = "AI assistance disabled or unavailable")})
    public ResponseEntity<AiDtos.QuestionVariantView> generateVariant(
            @PathVariable("orgId") String orgId, @PathVariable("questionId") String questionId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(variantService.generateVariant(questionId));
    }

    @GetMapping("/{questionId}/versions")
    @PreAuthorize("hasAuthority('QUESTION_READ')")
    @Operation(summary = "List version history", description = "All versions, newest first. "
            + "Historical versions remain readable forever.")
    public List<VersionSummaryView> listVersions(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId) {
        return questionService.listVersions(questionId);
    }

    @GetMapping("/{questionId}/versions/{versionNo}")
    @PreAuthorize("hasAuthority('QUESTION_READ')")
    @Operation(summary = "Get one version", description = "Full content of any version, "
            + "including historical ones (reproducibility guarantee).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Version content"),
            @ApiResponse(responseCode = "404", description = "No such version")})
    public VersionView getVersion(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId, @PathVariable("versionNo") int versionNo) {
        return questionService.getVersion(questionId, versionNo);
    }

    @PatchMapping("/{questionId}/versions/{versionNo}")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Update a draft version", description = "Replaces the draft's content. "
            + "Published/archived versions are immutable (409 VERSION_IMMUTABLE).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Draft updated"),
            @ApiResponse(responseCode = "404", description = "No such version"),
            @ApiResponse(responseCode = "409", description = "Version is published and immutable"),
            @ApiResponse(responseCode = "422", description = "Invalid content")})
    public VersionView updateVersion(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId, @PathVariable("versionNo") int versionNo,
            @Valid @RequestBody UpdateVersionRequest request) {
        return questionService.updateVersion(questionId, versionNo, request);
    }

    @PostMapping("/{questionId}/versions/{versionNo}/publish")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Publish a draft version", description = "Transactional: validates "
            + "completeness, archives the superseded published version, freezes this draft and "
            + "moves the head pointer. At most one published version exists at any time.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Version published"),
            @ApiResponse(responseCode = "404", description = "No such version"),
            @ApiResponse(responseCode = "409", description = "Already published or concurrent publish"),
            @ApiResponse(responseCode = "422", description = "Content not publishable")})
    public QuestionDetailResponse publishVersion(@PathVariable("orgId") String orgId,
            @PathVariable("questionId") String questionId, @PathVariable("versionNo") int versionNo) {
        return questionService.publishVersion(questionId, versionNo);
    }
}
