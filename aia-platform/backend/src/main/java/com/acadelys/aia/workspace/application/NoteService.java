package com.acadelys.aia.workspace.application;

import com.acadelys.aia.candidate.application.ApplicationService;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.security.port.UserDirectory;
import com.acadelys.aia.workspace.api.dto.WorkspaceDtos;
import com.acadelys.aia.workspace.domain.ApplicationNote;
import com.acadelys.aia.workspace.infrastructure.ApplicationNoteRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Internal recruiter notes of one application (P10 §16). Notes are
 * recruiter-only material — the candidate module never serializes them
 * anywhere a candidate token can reach. A note is a signed statement:
 * editing and deleting are strictly author-only, regardless of role.
 */
@Service
public class NoteService {

    private final ApplicationNoteRepository noteRepository;
    private final ApplicationService applicationService;
    private final UserDirectory userDirectory;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    public NoteService(ApplicationNoteRepository noteRepository,
            ApplicationService applicationService, UserDirectory userDirectory,
            AuditService auditService, CurrentContext currentContext, Clock clock) {
        this.noteRepository = noteRepository;
        this.applicationService = applicationService;
        this.userDirectory = userDirectory;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /** All notes of the application, newest first, with author names. */
    @Transactional(readOnly = true)
    public List<WorkspaceDtos.NoteView> list(String applicationPublicId) {
        Application application = applicationService.requireApplication(applicationPublicId);
        Long userId = currentContext.requireUser().id();
        List<ApplicationNote> notes =
                noteRepository.findByApplicationIdOrderByIdDesc(application.getId());
        Map<Long, UserDirectory.UserView> authors = userDirectory.usersByIds(
                notes.stream().map(ApplicationNote::getAuthorUserId).distinct().toList());
        return notes.stream().map(note -> toView(note, authors, userId)).toList();
    }

    @Transactional
    public WorkspaceDtos.NoteView create(String applicationPublicId,
            WorkspaceDtos.NoteRequest request) {
        Application application = applicationService.requireApplication(applicationPublicId);
        Long userId = currentContext.requireUser().id();
        LocalDateTime now = LocalDateTime.now(clock);

        ApplicationNote note = noteRepository.save(ApplicationNote.create(
                UlidCreator.getUlid().toString(), application.getOrgId(), application.getId(),
                userId, request.body().trim(), now));

        auditService.recordEntityEvent(AuditActions.APPLICATION_NOTE_CREATED, userId,
                application.getOrgId(), "APPLICATION_NOTE", note.getPublicId(),
                Map.of("application", application.getPublicId()));
        return toView(note, userDirectory.usersByIds(List.of(userId)), userId);
    }

    @Transactional
    public WorkspaceDtos.NoteView edit(String applicationPublicId, String notePublicId,
            WorkspaceDtos.NoteRequest request) {
        ApplicationNote note = requireOwnNote(applicationPublicId, notePublicId);
        Long userId = currentContext.requireUser().id();
        note.edit(request.body().trim(), LocalDateTime.now(clock));

        auditService.recordEntityEvent(AuditActions.APPLICATION_NOTE_UPDATED, userId,
                note.getOrgId(), "APPLICATION_NOTE", note.getPublicId(), Map.of());
        return toView(note, userDirectory.usersByIds(List.of(userId)), userId);
    }

    @Transactional
    public void delete(String applicationPublicId, String notePublicId) {
        ApplicationNote note = requireOwnNote(applicationPublicId, notePublicId);
        Long userId = currentContext.requireUser().id();
        noteRepository.delete(note);

        auditService.recordEntityEvent(AuditActions.APPLICATION_NOTE_DELETED, userId,
                note.getOrgId(), "APPLICATION_NOTE", note.getPublicId(), Map.of());
    }

    /**
     * Resolves the note inside the caller's organization AND the addressed
     * application, then enforces the author-only rule. A foreign or
     * mismatched note is a plain 404 — no existence hints.
     */
    private ApplicationNote requireOwnNote(String applicationPublicId, String notePublicId) {
        Application application = applicationService.requireApplication(applicationPublicId);
        ApplicationNote note = noteRepository
                .findByPublicIdAndOrgId(notePublicId, application.getOrgId())
                .filter(found -> found.getApplicationId().equals(application.getId()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND,
                        "The note does not exist on this application."));
        if (!note.getAuthorUserId().equals(currentContext.requireUser().id())) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCodes.NOTE_NOT_EDITABLE,
                    "Only the author of a note can modify it.");
        }
        return note;
    }

    private WorkspaceDtos.NoteView toView(ApplicationNote note,
            Map<Long, UserDirectory.UserView> authors, Long currentUserId) {
        UserDirectory.UserView author = authors.get(note.getAuthorUserId());
        return new WorkspaceDtos.NoteView(note.getPublicId(), note.getBody(),
                author == null ? null : author.fullName(),
                note.getAuthorUserId().equals(currentUserId),
                note.getCreatedAt(), note.getUpdatedAt());
    }
}
