package com.acadelys.aia.liveinterview.application;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.domain.LiveInterviewDocument;
import com.acadelys.aia.liveinterview.infrastructure.LiveInterviewDocumentRepository;
import com.acadelys.aia.liveinterview.infrastructure.LiveInterviewRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Server-authoritative collaborative editor for live interviews (B1).
 *
 * <p>Every edit op is applied serially to the persisted document (a
 * per-interview JVM lock) with its offsets clamped to the current content, so
 * concurrent typing cannot crash the state: the server document is always the
 * rebasing base. The applied op is then broadcast by the API layer. Clients
 * converge by replaying the op sequence from a snapshot ({@code opSequence})
 * read over REST.</p>
 */
@Service
public class LiveEditorService {

    public static final int MAX_OP_LENGTH = 100_000;
    public static final String TYPE_REPLACE = "replace";

    /** Per-interview lock to serialize op application on one instance. */
    private final Map<String, ReentrantLock> interviewLocks = new ConcurrentHashMap<>();

    private final LiveInterviewDocumentRepository documentRepository;
    private final LiveInterviewRepository interviewRepository;
    private final CurrentContext currentContext;
    private final Clock clock;

    public LiveEditorService(LiveInterviewDocumentRepository documentRepository,
            LiveInterviewRepository interviewRepository, CurrentContext currentContext, Clock clock) {
        this.documentRepository = documentRepository;
        this.interviewRepository = interviewRepository;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /** Snapshot of the shared document (op sequence + content). */
    public record EditorSnapshot(long opSequence, String content) {
    }

    /** Outcome of applying one accepted edit op. */
    public record AppliedOp(String interviewPublicId, long opSequence, String clientOpId,
            String editorDisplayName, Long fromParticipantId, int from, int to, String insert,
            LocalDateTime appliedAt) {
    }

    /**
     * Reads (and lazily creates) the shared document of an interview.
     */
    @Transactional(readOnly = true)
    public EditorSnapshot snapshot(String interviewPublicId) {
        LiveInterview interview = requireInterview(interviewPublicId);
        LiveInterviewDocument document = documentRepository
                .findByLiveInterviewId(interview.getId()).orElse(null);
        if (document == null) {
            return new EditorSnapshot(0L, "");
        }
        return new EditorSnapshot(document.getOpSequence(), document.getContent());
    }

    /**
     * Applies one edit op authored by an authenticated user.
     *
     * @param payload the op; only {@code type == "replace"} is supported
     * @param fromParticipantId resolved participant id of the sender (nullable)
     */
    @Transactional
    public AppliedOp applyOp(String interviewPublicId, String clientOpId, int from, int to,
            String insert, AuthenticatedUser user, Long fromParticipantId) {
        return applyOpInternal(interviewPublicId, clientOpId, from, to, insert,
                user.id(), user.fullName(), fromParticipantId, false);
    }

    /** Applies an edit authored by a candidate authenticated with an invitation token. */
    @Transactional
    public AppliedOp applyCandidateOp(String interviewPublicId, String clientOpId, int from, int to,
            String insert, Long candidateId, String displayName, Long fromParticipantId) {
        return applyOpInternal(interviewPublicId, clientOpId, from, to, insert,
                candidateId, displayName, fromParticipantId, true);
    }

    private AppliedOp applyOpInternal(String interviewPublicId, String clientOpId, int from, int to,
            String insert, Long editorId, String displayName, Long fromParticipantId,
            boolean candidateAccess) {
        if (clientOpId == null || clientOpId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "clientOpId is required.");
        }
        if (insert == null) {
            insert = "";
        }
        if (insert.length() > MAX_OP_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "Op is too large.");
        }
        if (from < 0 || to < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "Op range must be non-negative.");
        }

        LiveInterview interview = candidateAccess
                ? interviewRepository.findByPublicId(interviewPublicId)
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                                ErrorCodes.RESOURCE_NOT_FOUND, "Live interview not found."))
                : requireInterview(interviewPublicId);
        requireActiveInterview(interview);

        ReentrantLock lock = interviewLocks.computeIfAbsent(interviewPublicId,
                key -> new ReentrantLock());
        LocalDateTime now = LocalDateTime.now(clock);
        lock.lock();
        try {
            LiveInterviewDocument document = documentRepository
                    .findByLiveInterviewId(interview.getId())
                    .orElseGet(() -> documentRepository.save(
                            LiveInterviewDocument.create(interview.getId(), now)));

            String content = document.getContent();
            int length = content.length();
            int f = Math.min(Math.max(from, 0), length);
            int t = Math.min(Math.max(Math.max(to, f), 0), length);

            document.apply(f, t, insert, editorId, now);
            documentRepository.save(document);

            return new AppliedOp(interviewPublicId, document.getOpSequence(), clientOpId,
                    displayName, fromParticipantId, f, t, insert, now);
        } finally {
            lock.unlock();
        }
    }

    private LiveInterview requireInterview(String publicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        return interviewRepository.findByPublicIdAndOrgId(publicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Live interview not found."));
    }

    private static void requireActiveInterview(LiveInterview interview) {
        if (!interview.getStatus().isActive()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "Cannot edit an inactive interview.");
        }
    }
}