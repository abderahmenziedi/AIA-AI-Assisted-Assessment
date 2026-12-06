package com.acadelys.aia.workspace.api;

import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.common.web.PageResponse;
import com.acadelys.aia.workspace.api.dto.WorkspaceDtos;
import com.acadelys.aia.workspace.application.DecisionService;
import com.acadelys.aia.workspace.application.NoteService;
import com.acadelys.aia.workspace.application.TimelineService;
import com.acadelys.aia.workspace.application.WorkspaceQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The recruiter application workspace (P10): one composed read for the
 * candidate header/summary/pipeline, the derived timeline, internal notes,
 * the append-only decision flow and the enriched job application list.
 * Tenant isolation is structural — every lookup resolves the application
 * (or job) inside the caller's validated organization, and a foreign id is
 * indistinguishable from a missing one (404).
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
@Tag(name = "Application workspace",
        description = "Recruiter decision workspace over one application")
public class ApplicationWorkspaceController {

    private final WorkspaceQueryService workspaceQueryService;
    private final TimelineService timelineService;
    private final NoteService noteService;
    private final DecisionService decisionService;

    public ApplicationWorkspaceController(WorkspaceQueryService workspaceQueryService,
            TimelineService timelineService, NoteService noteService,
            DecisionService decisionService) {
        this.workspaceQueryService = workspaceQueryService;
        this.timelineService = timelineService;
        this.noteService = noteService;
        this.decisionService = decisionService;
    }

    // ------------------------------------------------------------------
    // Workspace + timeline
    // ------------------------------------------------------------------

    @GetMapping("/applications/{applicationId}/workspace")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "Candidate workspace of an application",
            description = "One composed read: candidate identity, job, invitation state, "
                    + "assessment progress over the snapshotted pipeline steps, the compact "
                    + "current score state (full breakdown stays on the P9 score endpoints), "
                    + "the current decision with availability, and the note count.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Workspace view"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization")})
    public WorkspaceDtos.WorkspaceView workspace(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return workspaceQueryService.workspace(applicationId);
    }

    @GetMapping("/applications/{applicationId}/timeline")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "Application timeline",
            description = "Real persisted events only, merged chronologically (newest first) "
                    + "from the audit trail, invitations, the assessment session, immutable "
                    + "score results, manual evaluations, verdict overrides, decisions and "
                    + "notes. Nothing is fabricated.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Timeline events"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization")})
    public List<WorkspaceDtos.TimelineEvent> timeline(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return timelineService.timeline(applicationId);
    }

    // ------------------------------------------------------------------
    // Notes
    // ------------------------------------------------------------------

    @GetMapping("/applications/{applicationId}/notes")
    @PreAuthorize("hasAuthority('APPLICATION_NOTE_READ')")
    @Operation(summary = "List internal notes", description = "Recruiter-internal notes of the "
            + "application, newest first. Never visible to candidates.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Notes"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization")})
    public List<WorkspaceDtos.NoteView> listNotes(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return noteService.list(applicationId);
    }

    @PostMapping("/applications/{applicationId}/notes")
    @PreAuthorize("hasAuthority('APPLICATION_NOTE_WRITE')")
    @Operation(summary = "Add a note")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Note created"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization"),
            @ApiResponse(responseCode = "422", description = "Empty or oversized body")})
    public ResponseEntity<WorkspaceDtos.NoteView> createNote(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @Valid @RequestBody WorkspaceDtos.NoteRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(noteService.create(applicationId, request));
    }

    @PatchMapping("/applications/{applicationId}/notes/{noteId}")
    @PreAuthorize("hasAuthority('APPLICATION_NOTE_WRITE')")
    @Operation(summary = "Edit an own note", description = "A note is a signed statement: only "
            + "its author can edit it, regardless of role.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Note updated"),
            @ApiResponse(responseCode = "403", description = "Not the author of the note"),
            @ApiResponse(responseCode = "404", description = "No such note on this application"),
            @ApiResponse(responseCode = "422", description = "Empty or oversized body")})
    public WorkspaceDtos.NoteView editNote(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @PathVariable("noteId") String noteId,
            @Valid @RequestBody WorkspaceDtos.NoteRequest request) {
        return noteService.edit(applicationId, noteId, request);
    }

    @DeleteMapping("/applications/{applicationId}/notes/{noteId}")
    @PreAuthorize("hasAuthority('APPLICATION_NOTE_WRITE')")
    @Operation(summary = "Delete an own note")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Note deleted"),
            @ApiResponse(responseCode = "403", description = "Not the author of the note"),
            @ApiResponse(responseCode = "404", description = "No such note on this application")})
    public ResponseEntity<Void> deleteNote(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @PathVariable("noteId") String noteId) {
        noteService.delete(applicationId, noteId);
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------------------
    // Decisions
    // ------------------------------------------------------------------

    @GetMapping("/applications/{applicationId}/decisions")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "Decision history", description = "Append-only decision history, newest "
            + "first. The current decision is the first entry; earlier entries are never "
            + "mutated or deleted.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Decisions"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization")})
    public List<WorkspaceDtos.DecisionView> decisions(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        return decisionService.history(applicationId);
    }

    @PostMapping("/applications/{applicationId}/decision")
    @PreAuthorize("hasAuthority('DECISION_MAKE')")
    @Operation(summary = "Record a hiring decision", description = "Appends a decision (HIRE, "
            + "MAYBE, NO_HIRE) to the history. NO_HIRE requires a reason. Blocked with 409 "
            + "while the current score requires manual review. The optional expectedCurrent "
            + "guard fails with 409 when another recruiter decided in the meantime.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Decision recorded; returns the history"),
            @ApiResponse(responseCode = "404", description = "No such application in this organization"),
            @ApiResponse(responseCode = "409", description = "Blocked by pending review, stale "
                    + "expectedCurrent, or identical current decision"),
            @ApiResponse(responseCode = "422", description = "Missing NO_HIRE reason")})
    public ResponseEntity<List<WorkspaceDtos.DecisionView>> decide(
            @PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId,
            @Valid @RequestBody WorkspaceDtos.DecisionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(decisionService.decide(applicationId, request));
    }

    // ------------------------------------------------------------------
    // Job workspace applications area
    // ------------------------------------------------------------------

    @GetMapping("/jobs/{jobId}/applications/metrics")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "Application metrics of a job", description = "Honest aggregates: "
            + "application count, completed assessments, pending manual reviews, average "
            + "current score, hired and rejected counts (current decisions).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Metrics"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization")})
    public WorkspaceDtos.JobApplicationMetrics metrics(@PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId) {
        return workspaceQueryService.metrics(jobId);
    }

    @GetMapping("/jobs/{jobId}/applications/workspace")
    @PreAuthorize("hasAuthority('CANDIDATE_READ')")
    @Operation(summary = "Enriched application list of a job", description = "Server-side "
            + "filtered, sorted, paginated applications enriched with assessment status, "
            + "current score and current decision. Sorts: createdAt, candidateName, "
            + "lastActivity, completedAt, score, reviewFirst.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Application page"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization"),
            @ApiResponse(responseCode = "422", description = "Invalid filter value")})
    @SuppressWarnings("checkstyle:ParameterNumber")
    public PageResponse<WorkspaceDtos.ApplicationRow> list(
            @PathVariable("orgId") String orgId,
            @PathVariable("jobId") String jobId,
            @Parameter(description = "Zero-based page index") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, 1–100") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "createdAt | candidateName | lastActivity | completedAt "
                    + "| score | reviewFirst")
            @RequestParam(defaultValue = "createdAt") String sort,
            @Parameter(description = "asc | desc") @RequestParam(defaultValue = "desc") String direction,
            @Parameter(description = "Application status filter")
            @RequestParam(required = false) ApplicationStatus status,
            @Parameter(description = "Case-insensitive candidate name/email search")
            @RequestParam(required = false) String q,
            @Parameter(description = "Assessment filter: NONE | READY | IN_PROGRESS | COMPLETED | EXPIRED")
            @RequestParam(required = false) String assessment,
            @Parameter(description = "Current decision filter: NONE | HIRE | MAYBE | NO_HIRE")
            @RequestParam(required = false) String decision,
            @Parameter(description = "Only applications whose current score requires manual review")
            @RequestParam(defaultValue = "false") boolean needsReview,
            @Parameter(description = "Minimum current score percent")
            @RequestParam(required = false) BigDecimal minScore,
            @Parameter(description = "Maximum current score percent")
            @RequestParam(required = false) BigDecimal maxScore) {
        return workspaceQueryService.list(jobId, page, size, sort, direction, status, q,
                assessment, decision, needsReview, minScore, maxScore);
    }
}
