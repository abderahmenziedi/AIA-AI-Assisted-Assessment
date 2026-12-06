package com.acadelys.aia.liveinterview.api;

import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.CandidateSummary;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.CandidateRoomLinkResponse;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.ChangeStepRequest;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.ChatMessageResponse;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.CreateLiveInterviewRequest;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.CreateNoteRequest;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.EditorDocumentResponse;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.InterviewStateResponse;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.JobSummary;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.LiveInterviewResponse;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.LiveInterviewSummary;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.NoteResponse;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.ParticipantResponse;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.SendChatRequest;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.TimerSyncResponse;
import com.acadelys.aia.liveinterview.api.dto.LiveInterviewDtos.UpdateNoteRequest;
import com.acadelys.aia.liveinterview.application.LiveChatService;
import com.acadelys.aia.liveinterview.application.LiveEditorService;
import com.acadelys.aia.liveinterview.application.LiveInterviewService;
import com.acadelys.aia.liveinterview.application.LiveNoteService;
import com.acadelys.aia.liveinterview.application.LiveParticipantService;
import com.acadelys.aia.liveinterview.domain.LiveChatMessage;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.domain.LiveNote;
import com.acadelys.aia.liveinterview.domain.LiveParticipant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API for live interview management (P14 §15).
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/live-interviews")
@Tag(name = "Live Interviews", description = "Live interview lifecycle and management")
public class LiveInterviewController {

    private final LiveInterviewService interviewService;
    private final LiveParticipantService participantService;
    private final LiveChatService chatService;
    private final LiveNoteService noteService;
    private final LiveEditorService editorService;
    private final CurrentContext currentContext;
    private final Clock clock;

    public LiveInterviewController(LiveInterviewService interviewService,
            LiveParticipantService participantService, LiveChatService chatService,
            LiveNoteService noteService, LiveEditorService editorService,
            CurrentContext currentContext, Clock clock) {
        this.interviewService = interviewService;
        this.participantService = participantService;
        this.chatService = chatService;
        this.noteService = noteService;
        this.editorService = editorService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    // ========== Interview Lifecycle ==========

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_CREATE')")
    @Operation(summary = "Create a live interview",
            description = "Creates a new live interview for an application")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Interview created"),
            @ApiResponse(responseCode = "404", description = "Application not found"),
            @ApiResponse(responseCode = "409", description = "Active interview already exists")})
    public LiveInterviewResponse create(@PathVariable String orgId,
            @Valid @RequestBody CreateLiveInterviewRequest request) {
        LiveInterview interview = interviewService.create(
                request.applicationId(), request.scheduledAt(), request.durationMinutes());
        return toResponse(interview);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_READ')")
    @Operation(summary = "List active live interviews",
            description = "Lists all active live interviews in the organization")
    public List<LiveInterviewSummary> listActive(@PathVariable String orgId) {
        return interviewService.listActive().stream()
                .map(this::toSummary)
                .toList();
    }

    @GetMapping("/{interviewId}")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_READ')")
    @Operation(summary = "Get live interview details",
            description = "Gets full details of a live interview including participants")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Interview details"),
            @ApiResponse(responseCode = "404", description = "Interview not found")})
    public LiveInterviewResponse get(@PathVariable String orgId, @PathVariable String interviewId) {
        LiveInterview interview = interviewService.get(interviewId);
        return toResponse(interview);
    }

    @GetMapping("/{interviewId}/state")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_READ')")
    @Operation(summary = "Get interview state",
            description = "Gets current state with timer sync for reconnection")
    public InterviewStateResponse getState(@PathVariable String orgId, @PathVariable String interviewId) {
        LiveInterview interview = interviewService.get(interviewId);
        List<LiveParticipant> participants = participantService.getActiveParticipants(interview.getId());
        LocalDateTime now = LocalDateTime.now(clock);
        return new InterviewStateResponse(
                interview.getPublicId(),
                interview.getStatus(),
                interview.getCurrentStepId(),
                interview.elapsedMillis(now),
                interview.remainingMillis(now),
                now,
                participants.stream().map(this::toParticipantResponse).toList());
    }

    @PostMapping("/{interviewId}/open-lobby")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_MANAGE')")
    @Operation(summary = "Open the lobby",
            description = "Transitions from SCHEDULED to LOBBY")
    public LiveInterviewResponse openLobby(@PathVariable String orgId, @PathVariable String interviewId) {
        LiveInterviewService.OpenLobbyResult result = interviewService.openLobby(interviewId);
        return toResponse(result.interview(), result.candidateRoomUrl(), result.candidateRoomUrlExpiresAt());
    }

    @PostMapping("/{interviewId}/candidate-link")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_MANAGE')")
    @Operation(summary = "Create a candidate link",
            description = "Creates a fresh candidate link for manual delivery and retries email delivery")
    public CandidateRoomLinkResponse candidateLink(@PathVariable String orgId,
            @PathVariable String interviewId) {
        LiveInterviewService.CandidateRoomLink link =
                interviewService.issueCandidateRoomLinkForDelivery(interviewId);
        return new CandidateRoomLinkResponse(link.url(), link.expiresAt());
    }

    @PostMapping("/{interviewId}/start")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_MANAGE')")
    @Operation(summary = "Start the interview",
            description = "Transitions from LOBBY to LIVE and starts the timer")
    public LiveInterviewResponse start(@PathVariable String orgId, @PathVariable String interviewId) {
        LiveInterview interview = interviewService.start(interviewId);
        return toResponse(interview);
    }

    @PostMapping("/{interviewId}/pause")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_MANAGE')")
    @Operation(summary = "Pause the interview",
            description = "Pauses the interview timer")
    public LiveInterviewResponse pause(@PathVariable String orgId, @PathVariable String interviewId) {
        LiveInterview interview = interviewService.pause(interviewId);
        return toResponse(interview);
    }

    @PostMapping("/{interviewId}/resume")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_MANAGE')")
    @Operation(summary = "Resume the interview",
            description = "Resumes a paused interview")
    public LiveInterviewResponse resume(@PathVariable String orgId, @PathVariable String interviewId) {
        LiveInterview interview = interviewService.resume(interviewId);
        return toResponse(interview);
    }

    @PostMapping("/{interviewId}/complete")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_MANAGE')")
    @Operation(summary = "Complete the interview",
            description = "Ends the interview and marks it as completed")
    public LiveInterviewResponse complete(@PathVariable String orgId, @PathVariable String interviewId) {
        LiveInterview interview = interviewService.complete(interviewId);
        return toResponse(interview);
    }

    @PostMapping("/{interviewId}/cancel")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_MANAGE')")
    @Operation(summary = "Cancel the interview",
            description = "Cancels the interview")
    public LiveInterviewResponse cancel(@PathVariable String orgId, @PathVariable String interviewId) {
        LiveInterview interview = interviewService.cancel(interviewId);
        return toResponse(interview);
    }

    @PutMapping("/{interviewId}/step")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_MANAGE')")
    @Operation(summary = "Change current step",
            description = "Changes the current interview step")
    public LiveInterviewResponse changeStep(@PathVariable String orgId, @PathVariable String interviewId,
            @RequestBody ChangeStepRequest request) {
        LiveInterview interview = interviewService.changeStep(interviewId, request.stepId());
        return toResponse(interview);
    }

    @GetMapping("/{interviewId}/timer")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_READ')")
    @Operation(summary = "Get timer sync",
            description = "Gets server-authoritative timer state")
    public TimerSyncResponse getTimer(@PathVariable String orgId, @PathVariable String interviewId) {
        LiveInterview interview = interviewService.get(interviewId);
        LocalDateTime now = LocalDateTime.now(clock);
        return new TimerSyncResponse(
                interview.getStatus(),
                interview.elapsedMillis(now),
                interview.remainingMillis(now),
                now);
    }

    // ========== Participants ==========

    @GetMapping("/{interviewId}/participants")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_READ')")
    @Operation(summary = "Get participants",
            description = "Gets all participants in the interview")
    public List<ParticipantResponse> getParticipants(@PathVariable String orgId,
            @PathVariable String interviewId) {
        return interviewService.getParticipants(interviewId).stream()
                .map(this::toParticipantResponse)
                .toList();
    }

    // ========== Chat ==========

    @GetMapping("/{interviewId}/chat")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_READ')")
    @Operation(summary = "Get chat history",
            description = "Gets all chat messages for the interview")
    public List<ChatMessageResponse> getChat(@PathVariable String orgId, @PathVariable String interviewId) {
        return chatService.getMessages(interviewId).stream()
                .map(this::toChatResponse)
                .toList();
    }

    @PostMapping("/{interviewId}/chat")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_READ')")
    @Operation(summary = "Send chat message",
            description = "Sends a chat message to the interview room")
    public ChatMessageResponse sendChat(@PathVariable String orgId, @PathVariable String interviewId,
            @Valid @RequestBody SendChatRequest request) {
        LiveChatMessage message = chatService.sendAsUser(interviewId, request.message());
        return toChatResponse(message);
    }

    // ========== Collaborative Editor ==========

    @GetMapping("/{interviewId}/editor")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_READ')")
    @Operation(summary = "Get the shared editor document",
            description = "Gets the server-authoritative editor snapshot (content + op sequence) "
                    + "so reconnecting clients can replay ops with a higher sequence number")
    public EditorDocumentResponse getEditor(@PathVariable String orgId,
            @PathVariable String interviewId) {
        LiveEditorService.EditorSnapshot snapshot = editorService.snapshot(interviewId);
        return new EditorDocumentResponse(snapshot.opSequence(), snapshot.content());
    }

    // ========== Notes ==========

    @GetMapping("/{interviewId}/notes")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_EVALUATE')")
    @Operation(summary = "Get interviewer notes",
            description = "Gets all notes for the interview (interviewer-only)")
    public List<NoteResponse> getNotes(@PathVariable String orgId, @PathVariable String interviewId) {
        AuthenticatedUser user = currentContext.requireUser();
        return noteService.getNotes(interviewId).stream()
                .map(note -> toNoteResponse(note, user.id()))
                .toList();
    }

    @PostMapping("/{interviewId}/notes")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_EVALUATE')")
    @Operation(summary = "Create a note",
            description = "Creates a new interviewer note")
    @ResponseStatus(HttpStatus.CREATED)
    public NoteResponse createNote(@PathVariable String orgId, @PathVariable String interviewId,
            @Valid @RequestBody CreateNoteRequest request) {
        AuthenticatedUser user = currentContext.requireUser();
        LiveNote note = noteService.create(interviewId, request.stepId(), request.content());
        return toNoteResponse(note, user.id());
    }

    @PatchMapping("/{interviewId}/notes/{noteId}")
    @PreAuthorize("hasAuthority('LIVE_INTERVIEW_EVALUATE')")
    @Operation(summary = "Update a note",
            description = "Updates an existing note (author only)")
    public NoteResponse updateNote(@PathVariable String orgId, @PathVariable String interviewId,
            @PathVariable String noteId, @Valid @RequestBody UpdateNoteRequest request) {
        AuthenticatedUser user = currentContext.requireUser();
        LiveNote note = noteService.update(interviewId, noteId, request.content());
        return toNoteResponse(note, user.id());
    }

    // ========== Mappers ==========

    private LiveInterviewResponse toResponse(LiveInterview interview) {
        return toResponse(interview, null, null);
    }

    private LiveInterviewResponse toResponse(LiveInterview interview, String candidateRoomUrl,
            LocalDateTime candidateRoomUrlExpiresAt) {
        Application application = interviewService.getApplication(interview);
        Job job = interviewService.getJob(interview);
        Candidate candidate = interviewService.getCandidate(interview);
        List<LiveParticipant> participants = participantService.getAllParticipants(interview.getId());
        LocalDateTime now = LocalDateTime.now(clock);

        return new LiveInterviewResponse(
                interview.getPublicId(),
                application.getPublicId(),
                interview.getSessionId() != null ? interview.getSessionId().toString() : null,
                interview.getStatus(),
                interview.getScheduledAt(),
                interview.getStartedAt(),
                interview.getEndedAt(),
                interview.getDurationMinutes(),
                interview.elapsedMillis(now),
                interview.remainingMillis(now),
                interview.getCurrentStepId(),
                interview.getCreatedAt(),
                interview.getUpdatedAt(),
                new JobSummary(job.getPublicId(), job.getTitle()),
                new CandidateSummary(candidate.getPublicId(), candidate.getFullName(), candidate.getEmail()),
                participants.stream().map(this::toParticipantResponse).toList(),
                candidateRoomUrl,
                candidateRoomUrlExpiresAt);
    }

    private LiveInterviewSummary toSummary(LiveInterview interview) {
        Application application = interviewService.getApplication(interview);
        Job job = interviewService.getJob(interview);
        Candidate candidate = interviewService.getCandidate(interview);
        int participantCount = participantService.countActiveParticipants(interview.getId());

        return new LiveInterviewSummary(
                interview.getPublicId(),
                application.getPublicId(),
                interview.getStatus(),
                interview.getScheduledAt(),
                interview.getDurationMinutes(),
                job.getTitle(),
                candidate.getFullName(),
                participantCount);
    }

    private ParticipantResponse toParticipantResponse(LiveParticipant participant) {
        return new ParticipantResponse(
                participant.getId(),
                participant.getParticipantType(),
                participant.getDisplayName(),
                participant.getPresenceStatus(),
                participant.getJoinedAt(),
                participant.getLastSeenAt());
    }

    private ChatMessageResponse toChatResponse(LiveChatMessage message) {
        return new ChatMessageResponse(
                message.getPublicId(),
                message.getSenderType(),
                message.getSenderDisplay(),
                message.getMessage(),
                message.getCreatedAt());
    }

    private NoteResponse toNoteResponse(LiveNote note, Long currentUserId) {
        return new NoteResponse(
                note.getPublicId(),
                note.getStepId(),
                null, // authorName would need lookup
                note.getContent(),
                note.getCreatedAt(),
                note.getUpdatedAt(),
                note.getAuthorUserId().equals(currentUserId));
    }
}
