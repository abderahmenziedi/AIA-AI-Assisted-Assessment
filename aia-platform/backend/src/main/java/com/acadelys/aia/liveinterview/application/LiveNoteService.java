package com.acadelys.aia.liveinterview.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.domain.LiveNote;
import com.acadelys.aia.liveinterview.infrastructure.LiveInterviewRepository;
import com.acadelys.aia.liveinterview.infrastructure.LiveNoteRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Interviewer notes management for live interviews (P14 §11).
 *
 * <p>Notes are interviewer-private and integrate with the P9 scoring engine.</p>
 */
@Service
public class LiveNoteService {

    private final LiveNoteRepository noteRepository;
    private final LiveInterviewRepository interviewRepository;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    public LiveNoteService(LiveNoteRepository noteRepository, LiveInterviewRepository interviewRepository,
            AuditService auditService, CurrentContext currentContext, Clock clock) {
        this.noteRepository = noteRepository;
        this.interviewRepository = interviewRepository;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /**
     * Creates a new note for a live interview.
     */
    @Transactional
    public LiveNote create(String interviewPublicId, Long stepId, String content) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);

        if (content == null || content.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "Note content cannot be empty.");
        }

        LiveNote note = LiveNote.create(
                UlidCreator.getUlid().toString(),
                interview.getId(),
                stepId,
                user.id(),
                content,
                now);

        note = noteRepository.save(note);

        auditService.recordEntityEvent(AuditActions.LIVE_NOTE_CREATED, user.id(), orgId,
                "LIVE_NOTE", note.getPublicId(),
                Map.of("interviewId", interview.getPublicId()));

        return note;
    }

    /**
     * Updates an existing note.
     */
    @Transactional
    public LiveNote update(String interviewPublicId, String notePublicId, String content) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);

        LiveNote note = noteRepository.findByPublicIdAndLiveInterviewId(notePublicId, interview.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Note not found."));

        // Only the author can edit their notes
        if (!note.getAuthorUserId().equals(user.id())) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN,
                    "You can only edit your own notes.");
        }

        if (content == null || content.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "Note content cannot be empty.");
        }

        note.update(content, now);

        auditService.recordEntityEvent(AuditActions.LIVE_NOTE_UPDATED, user.id(), orgId,
                "LIVE_NOTE", note.getPublicId(), Map.of());

        return note;
    }

    /**
     * Gets all notes for a live interview.
     */
    @Transactional(readOnly = true)
    public List<LiveNote> getNotes(String interviewPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        return noteRepository.findByLiveInterviewIdOrderByCreatedAtAsc(interview.getId());
    }

    /**
     * Gets notes for a specific step.
     */
    @Transactional(readOnly = true)
    public List<LiveNote> getNotesByStep(String interviewPublicId, Long stepId) {
        Long orgId = currentContext.requireOrganization().orgId();
        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        return noteRepository.findByLiveInterviewIdAndStepIdOrderByCreatedAtAsc(interview.getId(), stepId);
    }

    /**
     * Gets notes by the current user.
     */
    @Transactional(readOnly = true)
    public List<LiveNote> getMyNotes(String interviewPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        return noteRepository.findByLiveInterviewIdAndAuthorUserIdOrderByCreatedAtAsc(
                interview.getId(), user.id());
    }

    private LiveInterview requireInterview(String publicId, Long orgId) {
        return interviewRepository.findByPublicIdAndOrgId(publicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Live interview not found."));
    }
}
