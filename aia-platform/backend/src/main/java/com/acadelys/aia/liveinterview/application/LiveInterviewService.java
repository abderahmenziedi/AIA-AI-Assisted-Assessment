package com.acadelys.aia.liveinterview.application;

import com.acadelys.aia.candidate.application.ApplicationService;
import com.acadelys.aia.candidate.application.InvitationTokens;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.infrastructure.CandidateRepository;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.liveinterview.domain.LiveEvent;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.domain.LiveInterviewStatus;
import com.acadelys.aia.liveinterview.domain.LiveParticipant;
import com.acadelys.aia.liveinterview.domain.ParticipantType;
import com.acadelys.aia.liveinterview.domain.PresenceStatus;
import com.acadelys.aia.liveinterview.infrastructure.LiveEventRepository;
import com.acadelys.aia.liveinterview.infrastructure.LiveInterviewRepository;
import com.acadelys.aia.liveinterview.infrastructure.LiveParticipantRepository;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.infrastructure.AssessmentSessionRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Core live interview lifecycle management (P14 §2).
 *
 * <p>Handles creation, state transitions, and participant management.
 * The server is the sole authority for the interview lifecycle.</p>
 */
@Service
public class LiveInterviewService {

    private static final Logger log = LoggerFactory.getLogger(LiveInterviewService.class);

    private static final Set<LiveInterviewStatus> ACTIVE_STATUSES = Set.of(
            LiveInterviewStatus.SCHEDULED,
            LiveInterviewStatus.LOBBY,
            LiveInterviewStatus.LIVE,
            LiveInterviewStatus.PAUSED);

    private static final Set<PresenceStatus> ACTIVE_PRESENCE = Set.of(
            PresenceStatus.JOINED,
            PresenceStatus.RECONNECTING);

    private final LiveInterviewRepository interviewRepository;
    private final LiveParticipantRepository participantRepository;
    private final LiveEventRepository eventRepository;
    private final ApplicationService applicationService;
    private final AssessmentSessionRepository sessionRepository;
    private final CandidateRepository candidateRepository;
    private final JobRepository jobRepository;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final LiveInterviewBroadcasterPort broadcaster;
    private final Clock clock;
    private final LiveRoomLinkNotifier roomLinkNotifier;
    private final String publicBaseUrl;

    public LiveInterviewService(LiveInterviewRepository interviewRepository,
            LiveParticipantRepository participantRepository, LiveEventRepository eventRepository,
            ApplicationService applicationService, AssessmentSessionRepository sessionRepository,
            CandidateRepository candidateRepository, JobRepository jobRepository,
            AuditService auditService, CurrentContext currentContext,
            LiveInterviewBroadcasterPort broadcaster, Clock clock,
            LiveRoomLinkNotifier roomLinkNotifier,
            @Value("${aia.public-base-url}") String publicBaseUrl) {
        this.roomLinkNotifier = roomLinkNotifier;
        this.publicBaseUrl = publicBaseUrl.endsWith("/")
                ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
        this.interviewRepository = interviewRepository;
        this.participantRepository = participantRepository;
        this.eventRepository = eventRepository;
        this.applicationService = applicationService;
        this.sessionRepository = sessionRepository;
        this.candidateRepository = candidateRepository;
        this.jobRepository = jobRepository;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.broadcaster = broadcaster;
        this.clock = clock;
    }

    /**
     * Creates a new live interview for an application.
     */
    @Transactional
    public LiveInterview create(String applicationPublicId, LocalDateTime scheduledAt, int durationMinutes) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        Application application = applicationService.requireApplication(applicationPublicId);

        // A candidate can only enter a room once their application is accepted,
        // so a room for any other status could never be joined.
        if (application.getStatus() != ApplicationStatus.ACCEPTED) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "A live interview can only be scheduled for an accepted application.");
        }

        // Check for existing active interview
        if (interviewRepository.existsByApplicationIdAndStatusIn(application.getId(), ACTIVE_STATUSES)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "An active live interview already exists for this application.");
        }

        // Get or create assessment session
        AssessmentSession session = sessionRepository.findByApplicationId(application.getId()).orElse(null);

        Candidate candidate = candidateRepository.findById(application.getCandidateId())
                .orElseThrow(() -> new IllegalStateException("Application without candidate"));

        LiveInterview interview = LiveInterview.create(
                UlidCreator.getUlid().toString(),
                orgId,
                application.getId(),
                session != null ? session.getId() : null,
                user.id(),
                scheduledAt,
                durationMinutes > 0 ? durationMinutes : 60,
                now);

        interview = interviewRepository.save(interview);

        // Create interviewer participant
        LiveParticipant interviewer = LiveParticipant.createInterviewer(
                interview.getId(), user.id(), user.fullName(), now);
        participantRepository.save(interviewer);

        // Create candidate participant
        LiveParticipant candidateParticipant = LiveParticipant.createCandidate(
                interview.getId(), candidate.getId(), candidate.getFullName(), now);
        participantRepository.save(candidateParticipant);

        // Record event
        recordEvent(interview.getId(), "INTERVIEW_CREATED", user.id(), "USER",
                Map.of("applicationId", applicationPublicId, "scheduledAt",
                        scheduledAt != null ? scheduledAt.toString() : "immediate"));

        auditService.recordEntityEvent(AuditActions.LIVE_INTERVIEW_CREATED, user.id(), orgId,
                "LIVE_INTERVIEW", interview.getPublicId(),
                Map.of("application", applicationPublicId, "durationMinutes", durationMinutes));

        return interview;
    }

    /**
     * Opens the lobby for a scheduled interview.
     */
    @Transactional
    public OpenLobbyResult openLobby(String interviewPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        interview.transitionTo(LiveInterviewStatus.LOBBY, now);
        CandidateRoomLink roomLink = issueCandidateRoomLink(interview, now);

        recordEvent(interview.getId(), "LOBBY_OPENED", user.id(), "USER", Map.of());

        auditService.recordEntityEvent(AuditActions.LIVE_INTERVIEW_OPENED, user.id(), orgId,
                "LIVE_INTERVIEW", interview.getPublicId(), Map.of());

        broadcastState(interview);
        return new OpenLobbyResult(interview, roomLink.url(), roomLink.expiresAt());
    }

    /**
     * Issues a fresh candidate link for manual delivery or email retry.
     * The previous token is invalidated because only its hash is retained.
     */
    @Transactional
    public CandidateRoomLink issueCandidateRoomLinkForDelivery(String interviewPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        if (!ACTIVE_STATUSES.contains(interview.getStatus())
                || interview.getStatus() == LiveInterviewStatus.SCHEDULED) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "A candidate link is available only after the interview lobby is open.");
        }
        return issueCandidateRoomLink(interview, LocalDateTime.now(clock));
    }

    /**
     * Starts the live interview from the lobby.
     */
    @Transactional
    public LiveInterview start(String interviewPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        interview.transitionTo(LiveInterviewStatus.LIVE, now);

        recordEvent(interview.getId(), "INTERVIEW_STARTED", user.id(), "USER", Map.of());

        auditService.recordEntityEvent(AuditActions.LIVE_INTERVIEW_STARTED, user.id(), orgId,
                "LIVE_INTERVIEW", interview.getPublicId(), Map.of());

        broadcastState(interview);
        return interview;
    }

    /**
     * Pauses the live interview.
     */
    @Transactional
    public LiveInterview pause(String interviewPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        interview.transitionTo(LiveInterviewStatus.PAUSED, now);

        recordEvent(interview.getId(), "INTERVIEW_PAUSED", user.id(), "USER", Map.of());

        auditService.recordEntityEvent(AuditActions.LIVE_INTERVIEW_PAUSED, user.id(), orgId,
                "LIVE_INTERVIEW", interview.getPublicId(), Map.of());

        broadcastState(interview);
        return interview;
    }

    /**
     * Resumes a paused interview.
     */
    @Transactional
    public LiveInterview resume(String interviewPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        interview.transitionTo(LiveInterviewStatus.LIVE, now);

        recordEvent(interview.getId(), "INTERVIEW_RESUMED", user.id(), "USER", Map.of());

        auditService.recordEntityEvent(AuditActions.LIVE_INTERVIEW_RESUMED, user.id(), orgId,
                "LIVE_INTERVIEW", interview.getPublicId(), Map.of());

        broadcastState(interview);
        return interview;
    }

    /**
     * Completes the live interview.
     */
    @Transactional
    public LiveInterview complete(String interviewPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        interview.transitionTo(LiveInterviewStatus.COMPLETED, now);

        // Mark all active participants as left
        participantRepository.updateAllPresence(interview.getId(), ACTIVE_PRESENCE, PresenceStatus.LEFT);

        recordEvent(interview.getId(), "INTERVIEW_COMPLETED", user.id(), "USER", Map.of());

        auditService.recordEntityEvent(AuditActions.LIVE_INTERVIEW_COMPLETED, user.id(), orgId,
                "LIVE_INTERVIEW", interview.getPublicId(), Map.of());

        broadcastState(interview);
        return interview;
    }

    /**
     * Cancels the live interview.
     */
    @Transactional
    public LiveInterview cancel(String interviewPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        interview.transitionTo(LiveInterviewStatus.CANCELLED, now);

        // Mark all active participants as left
        participantRepository.updateAllPresence(interview.getId(), ACTIVE_PRESENCE, PresenceStatus.LEFT);

        recordEvent(interview.getId(), "INTERVIEW_CANCELLED", user.id(), "USER", Map.of());

        auditService.recordEntityEvent(AuditActions.LIVE_INTERVIEW_CANCELLED, user.id(), orgId,
                "LIVE_INTERVIEW", interview.getPublicId(), Map.of());

        broadcastState(interview);
        return interview;
    }

    /**
     * Changes the current step of the interview.
     */
    @Transactional
    public LiveInterview changeStep(String interviewPublicId, Long stepId) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);

        if (!interview.getStatus().isActive()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "Cannot change step on an inactive interview.");
        }

        interview.setCurrentStepId(stepId, now);

        recordEvent(interview.getId(), "STEP_CHANGED", user.id(), "USER",
                Map.of("stepId", stepId != null ? stepId : "null"));

        auditService.recordEntityEvent(AuditActions.LIVE_STEP_CHANGED, user.id(), orgId,
                "LIVE_INTERVIEW", interview.getPublicId(), Map.of("stepId", stepId));

        broadcastState(interview);
        return interview;
    }

    /**
     * Gets a live interview by public ID within the current organization.
     */
    @Transactional(readOnly = true)
    public LiveInterview get(String interviewPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        return requireInterview(interviewPublicId, orgId);
    }

    /**
     * Gets a live interview by public ID (for candidate access via token).
     */
    @Transactional(readOnly = true)
    public LiveInterview getByPublicId(String interviewPublicId) {
        return interviewRepository.findByPublicId(interviewPublicId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Live interview not found."));
    }

    /**
     * Lists all live interviews for an application.
     */
    @Transactional(readOnly = true)
    public List<LiveInterview> listByApplication(String applicationPublicId) {
        Application application = applicationService.requireApplication(applicationPublicId);
        return interviewRepository.findByApplicationIdOrderByCreatedAtDesc(application.getId());
    }

    /**
     * Lists active live interviews for the current organization.
     */
    @Transactional(readOnly = true)
    public List<LiveInterview> listActive() {
        Long orgId = currentContext.requireOrganization().orgId();
        return interviewRepository.findByOrgIdAndStatusInOrderByScheduledAtAsc(orgId, ACTIVE_STATUSES);
    }

    /**
     * Gets the participants for a live interview.
     */
    @Transactional(readOnly = true)
    public List<LiveParticipant> getParticipants(String interviewPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        return participantRepository.findByLiveInterviewId(interview.getId());
    }

    /**
     * Gets the active participants for a live interview.
     */
    @Transactional(readOnly = true)
    public List<LiveParticipant> getActiveParticipants(String interviewPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        return participantRepository.findByLiveInterviewIdAndPresenceStatusIn(
                interview.getId(), ACTIVE_PRESENCE);
    }

    /**
     * Gets the job associated with a live interview.
     */
    @Transactional(readOnly = true)
    public Job getJob(LiveInterview interview) {
        Application application = applicationService.requireApplicationById(interview.getApplicationId());
        return jobRepository.findById(application.getJobId())
                .orElseThrow(() -> new IllegalStateException("Application without job"));
    }

    /**
     * Gets the application associated with a live interview.
     */
    @Transactional(readOnly = true)
    public Application getApplication(LiveInterview interview) {
        return applicationService.requireApplicationById(interview.getApplicationId());
    }

    /**
     * Gets the candidate associated with a live interview.
     */
    @Transactional(readOnly = true)
    public Candidate getCandidate(LiveInterview interview) {
        Application application = applicationService.requireApplicationById(interview.getApplicationId());
        return candidateRepository.findById(application.getCandidateId())
                .orElseThrow(() -> new IllegalStateException("Application without candidate"));
    }

    /**
     * Issues the candidate's room link when the lobby opens: a fresh random token, stored only as
     * its hash, valid until the end of the interview plus two hours, and sent to the candidate.
     * A mail failure is logged by the notifier and never blocks the lobby.
     */
    private CandidateRoomLink issueCandidateRoomLink(LiveInterview interview, LocalDateTime now) {
        Candidate candidate = getCandidate(interview);
        String rawToken = InvitationTokens.generate();
        LocalDateTime expiresAt = now.plusMinutes(interview.getDurationMinutes() + 120L);
        interview.attachRoomLink(InvitationTokens.hash(rawToken), expiresAt);
        String roomUrl = publicBaseUrl + "/candidate/live/" + rawToken;
        roomLinkNotifier.notifyLobbyOpen(new LiveRoomLinkNotifier.Notice(
                candidate.getEmail(), candidate.getFullName(),
                roomUrl,
                interview.getDurationMinutes(), expiresAt));
        return new CandidateRoomLink(roomUrl, expiresAt);
    }

    public record OpenLobbyResult(
            LiveInterview interview,
            String candidateRoomUrl,
            LocalDateTime candidateRoomUrlExpiresAt
    ) {
    }

    public record CandidateRoomLink(
            String url,
            LocalDateTime expiresAt
    ) {
    }

    private LiveInterview requireInterview(String publicId, Long orgId) {
        return interviewRepository.findByPublicIdAndOrgId(publicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Live interview not found."));
    }

    private void recordEvent(Long interviewId, String eventType, Long actorUserId,
            String actorType, Map<String, Object> payload) {
        String payloadJson = payload.isEmpty() ? null : toJson(payload);
        LiveEvent event = LiveEvent.create(interviewId, eventType, actorUserId, actorType,
                payloadJson, LocalDateTime.now(clock));
        eventRepository.save(event);
    }

    /**
     * Pushes the interview state to connected room clients. Failures are
     * logged but never roll back the lifecycle transition.
     */
    private void broadcastState(LiveInterview interview) {
        try {
            broadcaster.broadcastState(interview.getPublicId(), interview);
        } catch (Exception ex) {
            log.warn("State broadcast failed for interview {}: {}",
                    interview.getPublicId(), ex.getMessage());
        }
    }

    private String toJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!first) {
                sb.append(",");
            }
            sb.append("\"").append(entry.getKey()).append("\":\"").append(entry.getValue()).append("\"");
            first = false;
        }
        sb.append("}");
        return sb.toString();
    }
}
