package com.acadelys.aia.liveinterview.application;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.liveinterview.domain.LiveChatMessage;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.infrastructure.LiveChatMessageRepository;
import com.acadelys.aia.liveinterview.infrastructure.LiveInterviewRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Chat message management for live interviews (P14 §12).
 */
@Service
public class LiveChatService {

    private static final int MAX_RECENT_MESSAGES = 100;

    private final LiveChatMessageRepository chatRepository;
    private final LiveInterviewRepository interviewRepository;
    private final CurrentContext currentContext;
    private final Clock clock;

    public LiveChatService(LiveChatMessageRepository chatRepository,
            LiveInterviewRepository interviewRepository, CurrentContext currentContext, Clock clock) {
        this.chatRepository = chatRepository;
        this.interviewRepository = interviewRepository;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /**
     * Sends a chat message as an authenticated user.
     */
    @Transactional
    public LiveChatMessage sendAsUser(String interviewPublicId, String message) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        requireActiveInterview(interview);

        if (message == null || message.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "Message cannot be empty.");
        }

        LiveChatMessage chatMessage = LiveChatMessage.fromUser(
                UlidCreator.getUlid().toString(),
                interview.getId(),
                user.id(),
                user.fullName(),
                message,
                now);

        return chatRepository.save(chatMessage);
    }

    /**
     * Sends a chat message as a candidate.
     */
    @Transactional
    public LiveChatMessage sendAsCandidate(String interviewPublicId, Long candidateId,
            String displayName, String message) {
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = interviewRepository.findByPublicId(interviewPublicId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Live interview not found."));

        requireActiveInterview(interview);

        if (message == null || message.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "Message cannot be empty.");
        }

        LiveChatMessage chatMessage = LiveChatMessage.fromCandidate(
                UlidCreator.getUlid().toString(),
                interview.getId(),
                candidateId,
                displayName,
                message,
                now);

        return chatRepository.save(chatMessage);
    }

    /**
     * Gets all chat messages for an interview.
     */
    @Transactional(readOnly = true)
    public List<LiveChatMessage> getMessages(String interviewPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        return chatRepository.findByLiveInterviewIdOrderByCreatedAtAsc(interview.getId());
    }

    /**
     * Gets recent chat messages for an interview (for reconnect recovery).
     */
    @Transactional(readOnly = true)
    public List<LiveChatMessage> getRecentMessages(Long interviewId) {
        return chatRepository.findByLiveInterviewIdOrderByCreatedAtDesc(
                interviewId, PageRequest.of(0, MAX_RECENT_MESSAGES));
    }

    /**
     * Gets chat messages for an interview by public ID (for candidate access).
     */
    @Transactional(readOnly = true)
    public List<LiveChatMessage> getMessagesByPublicId(String interviewPublicId) {
        LiveInterview interview = interviewRepository.findByPublicId(interviewPublicId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Live interview not found."));
        return chatRepository.findByLiveInterviewIdOrderByCreatedAtAsc(interview.getId());
    }

    private LiveInterview requireInterview(String publicId, Long orgId) {
        return interviewRepository.findByPublicIdAndOrgId(publicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Live interview not found."));
    }

    private void requireActiveInterview(LiveInterview interview) {
        if (!interview.getStatus().isActive()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "Cannot send messages to an inactive interview.");
        }
    }
}
