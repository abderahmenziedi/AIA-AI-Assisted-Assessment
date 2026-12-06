package com.acadelys.aia.candidate.application;

import com.acadelys.aia.candidate.api.dto.AcceptInvitationResponse;
import com.acadelys.aia.candidate.api.dto.CreateInvitationRequest;
import com.acadelys.aia.candidate.api.dto.InvitationPublicResponse;
import com.acadelys.aia.candidate.api.dto.InvitationResponse;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.candidate.domain.InvitationStatus;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.candidate.infrastructure.CandidateRepository;
import com.acadelys.aia.candidate.infrastructure.InvitationRepository;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.infrastructure.ratelimit.RateLimiterService;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.domain.PipelineStep;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.job.infrastructure.PipelineRepository;
import com.acadelys.aia.job.infrastructure.PipelineStepRepository;
import com.acadelys.aia.organization.domain.Organization;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invitation lifecycle (architecture doc §12, §18 R4).
 *
 * <p>Security invariants enforced here:</p>
 * <ul>
 *   <li>only SHA-256 hashes touch storage — the raw token lives in the
 *       create/resend response and nowhere else;</li>
 *   <li>at most one active invitation per application (resend = revoke the
 *       previous one + issue a fresh token, policy A);</li>
 *   <li>consumption is single-use and atomic (conditional update);</li>
 *   <li>expiration and revocation are enforced on the backend on every
 *       candidate-facing access, never just hidden in the UI;</li>
 *   <li>the public surface is rate limited per client IP.</li>
 * </ul>
 */
@Service
public class InvitationService {

    private static final Set<InvitationStatus> ACTIVE_STATUSES =
            Set.of(InvitationStatus.PENDING, InvitationStatus.SENT, InvitationStatus.OPENED);

    private final InvitationRepository invitationRepository;
    private final ApplicationRepository applicationRepository;
    private final CandidateRepository candidateRepository;
    private final JobRepository jobRepository;
    private final PipelineRepository pipelineRepository;
    private final PipelineStepRepository pipelineStepRepository;
    private final OrganizationRepository organizationRepository;
    private final ApplicationService applicationService;
    private final InvitationNotificationPort notificationPort;
    private final AssessmentSessionPort assessmentSessionPort;
    private final RateLimiterService rateLimiter;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;
    private final String publicBaseUrl;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public InvitationService(InvitationRepository invitationRepository,
            ApplicationRepository applicationRepository, CandidateRepository candidateRepository,
            JobRepository jobRepository, PipelineRepository pipelineRepository,
            PipelineStepRepository pipelineStepRepository, OrganizationRepository organizationRepository,
            ApplicationService applicationService, InvitationNotificationPort notificationPort,
            AssessmentSessionPort assessmentSessionPort,
            RateLimiterService rateLimiter, AuditService auditService, CurrentContext currentContext,
            Clock clock, @Value("${aia.public-base-url}") String publicBaseUrl) {
        this.invitationRepository = invitationRepository;
        this.applicationRepository = applicationRepository;
        this.candidateRepository = candidateRepository;
        this.jobRepository = jobRepository;
        this.pipelineRepository = pipelineRepository;
        this.pipelineStepRepository = pipelineStepRepository;
        this.organizationRepository = organizationRepository;
        this.applicationService = applicationService;
        this.notificationPort = notificationPort;
        this.assessmentSessionPort = assessmentSessionPort;
        this.rateLimiter = rateLimiter;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
        this.publicBaseUrl = publicBaseUrl.endsWith("/")
                ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
    }

    // ------------------------------------------------------------------
    // Recruiter operations (tenant-scoped, RBAC-guarded at the controller)
    // ------------------------------------------------------------------

    /**
     * Issues the invitation for an application. Fails when another
     * invitation is still active (use resend to replace it) or when the
     * application is withdrawn/accepted.
     */
    @Transactional
    public InvitationResponse create(String applicationPublicId, CreateInvitationRequest request) {
        Application application = applicationService.requireApplication(applicationPublicId);
        requireInvitable(application);

        Invitation current = invitationRepository
                .findFirstByApplicationIdOrderByIdDesc(application.getId()).orElse(null);
        LocalDateTime now = LocalDateTime.now(clock);
        if (current != null && current.getStatus().isActive() && !current.isExpired(now)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.INVITATION_ALREADY_ACTIVE,
                    "An active invitation already exists for this application. Resend to replace it.");
        }
        return issue(application, request.expiryDaysOrDefault(), AuditActions.INVITATION_CREATED, Map.of());
    }

    /**
     * Resend, policy A: the previous invitation is revoked (if still
     * active) and a fresh token is issued — never two live links at once.
     */
    @Transactional
    public InvitationResponse resend(String invitationPublicId, CreateInvitationRequest request) {
        Long orgId = currentContext.requireOrganization().orgId();
        Long userId = currentContext.requireUser().id();
        rateLimiter.consume("invitation-resend:user", String.valueOf(userId),
                rateLimiter.invitationResendUserRule());

        Invitation previous = requireInvitation(invitationPublicId, orgId);
        requireLatest(previous);
        Application application = requireApplicationById(previous.getApplicationId());
        requireInvitable(application);

        LocalDateTime now = LocalDateTime.now(clock);
        if (previous.getStatus().isActive()) {
            if (previous.isExpired(now)) {
                previous.expire(now);
            } else {
                previous.revoke(now);
            }
        }
        return issue(application, request.expiryDaysOrDefault(), AuditActions.INVITATION_RESENT,
                Map.of("previousInvitation", previous.getPublicId()));
    }

    /** Revocation: the token dies now; the application returns to APPLIED. */
    @Transactional
    public InvitationResponse revoke(String invitationPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        Long userId = currentContext.requireUser().id();
        Invitation invitation = requireInvitation(invitationPublicId, orgId);

        LocalDateTime now = LocalDateTime.now(clock);
        if (invitation.isExpired(now)) {
            invitation.expire(now);
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.INVITATION_NOT_ACTIVE,
                    "The invitation has already expired.");
        }
        invitation.revoke(now);

        Application application = requireApplicationById(invitation.getApplicationId());
        if (application.getStatus() == ApplicationStatus.INVITED) {
            application.transitionTo(ApplicationStatus.APPLIED, now);
        }
        auditService.recordEntityEvent(AuditActions.INVITATION_REVOKED, userId, orgId,
                "INVITATION", invitation.getPublicId(), Map.of());
        return toResponse(invitation, application, null);
    }

    /** Invitation history of one application (newest first, no tokens). */
    @Transactional(readOnly = true)
    public List<InvitationResponse> listByApplication(String applicationPublicId) {
        Application application = applicationService.requireApplication(applicationPublicId);
        return invitationRepository.findByApplicationIdOrderByIdDesc(application.getId()).stream()
                .map(invitation -> toResponse(invitation, application, null))
                .toList();
    }

    // ------------------------------------------------------------------
    // Candidate-facing public operations (token is the only credential)
    // ------------------------------------------------------------------

    /**
     * Resolves an invitation by raw token. Valid tokens return the safe
     * public shape (with the effective status, so the frontend can render
     * expired/revoked/used states); unknown tokens return 404 without
     * revealing whether an invitation ever existed. The first open of an
     * active invitation is recorded (SENT → OPENED + audit).
     */
    @Transactional
    public InvitationPublicResponse resolvePublic(String rawToken, String clientIp) {
        rateLimiter.consume("invitation-lookup:ip", clientIp, rateLimiter.invitationLookupIpRule());
        Invitation invitation = requireByToken(rawToken);

        LocalDateTime now = LocalDateTime.now(clock);
        if (invitation.isExpired(now)) {
            invitation.expire(now);
            auditService.recordEntityEvent(AuditActions.INVITATION_EXPIRED, null,
                    invitation.getOrgId(), "INVITATION", invitation.getPublicId(), Map.of());
        } else if (invitation.getStatus() == InvitationStatus.SENT
                || invitation.getStatus() == InvitationStatus.PENDING) {
            invitation.markOpened(now);
            auditService.recordEntityEvent(AuditActions.INVITATION_OPENED, null,
                    invitation.getOrgId(), "INVITATION", invitation.getPublicId(), Map.of());
        }

        Application application = requireApplicationById(invitation.getApplicationId());
        Candidate candidate = requireCandidateById(application.getCandidateId());
        Job job = requireJobById(application.getJobId());
        Organization organization = organizationRepository.findById(invitation.getOrgId()).orElse(null);

        InvitationStatus effective = invitation.effectiveStatus(now);
        return new InvitationPublicResponse(
                effective,
                organization == null ? null : organization.getName(),
                job.getTitle(),
                candidate.getFullName(),
                invitation.getExpiresAt(),
                effective.isActive() ? assessmentPreview(job) : null);
    }

    /**
     * Accepts an invitation — atomic single-use consumption. Expired,
     * revoked or already-used tokens fail with specific 410 codes; a lost
     * race on the conditional update reads as already used.
     */
    @Transactional
    public AcceptInvitationResponse accept(String rawToken, String clientIp) {
        rateLimiter.consume("invitation-accept:ip", clientIp, rateLimiter.invitationAcceptIpRule());
        Invitation invitation = requireByToken(rawToken);

        LocalDateTime now = LocalDateTime.now(clock);
        switch (invitation.effectiveStatus(now)) {
            case EXPIRED -> throw new ApiException(HttpStatus.GONE, ErrorCodes.INVITATION_EXPIRED,
                    "This invitation has expired.");
            case REVOKED -> throw new ApiException(HttpStatus.GONE, ErrorCodes.INVITATION_REVOKED,
                    "This invitation is no longer active.");
            case CONSUMED -> throw new ApiException(HttpStatus.GONE, ErrorCodes.INVITATION_ALREADY_USED,
                    "This invitation has already been used.");
            default -> {
                // still active — proceed to the atomic consumption below
            }
        }
        if (invitationRepository.consume(invitation.getId(), ACTIVE_STATUSES, now) == 0) {
            throw new ApiException(HttpStatus.GONE, ErrorCodes.INVITATION_ALREADY_USED,
                    "This invitation has already been used.");
        }

        Application application = requireApplicationById(invitation.getApplicationId());
        application.transitionTo(ApplicationStatus.ACCEPTED, now);

        Job job = requireJobById(application.getJobId());
        Organization organization = organizationRepository.findById(invitation.getOrgId()).orElse(null);
        auditService.recordEntityEvent(AuditActions.INVITATION_ACCEPTED, null,
                invitation.getOrgId(), "INVITATION", invitation.getPublicId(), Map.of());

        // P7: the session module snapshots the active pipeline into an
        // assessment session, inside this same transaction.
        boolean assessmentReady = assessmentSessionPort.onInvitationAccepted(application, invitation);

        return new AcceptInvitationResponse(job.getTitle(),
                organization == null ? null : organization.getName(), assessmentReady);
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    /** Creates, persists, dispatches and audits one fresh invitation. */
    private InvitationResponse issue(Application application, int expiryDays, String auditAction,
            Map<String, Object> extraMetadata) {
        Long userId = currentContext.requireUser().id();
        LocalDateTime now = LocalDateTime.now(clock);

        String rawToken = InvitationTokens.generate();
        Invitation invitation = Invitation.create(
                UlidCreator.getUlid().toString(), application.getOrgId(), application.getId(),
                InvitationTokens.hash(rawToken), now.plusDays(expiryDays), userId, now);

        Candidate candidate = requireCandidateById(application.getCandidateId());
        Job job = requireJobById(application.getJobId());
        Organization organization = organizationRepository.findById(application.getOrgId()).orElse(null);

        String invitationUrl = publicBaseUrl + "/candidate/invitations/" + rawToken;
        notificationPort.deliver(new InvitationNotificationPort.InvitationDelivery(
                candidate.getEmail(), candidate.getFullName(), job.getTitle(),
                organization == null ? null : organization.getName(),
                invitationUrl, invitation.getExpiresAt(), invitation.getPublicId()));
        invitation.markSent(now);
        invitationRepository.save(invitation);

        if (application.getStatus() == ApplicationStatus.APPLIED) {
            application.transitionTo(ApplicationStatus.INVITED, now);
        }

        Map<String, Object> metadata = new HashMap<>(extraMetadata);
        metadata.put("application", application.getPublicId());
        metadata.put("expiresAt", invitation.getExpiresAt().toString());
        auditService.recordEntityEvent(auditAction, userId, application.getOrgId(),
                "INVITATION", invitation.getPublicId(), metadata);

        return toResponse(invitation, application, invitationUrl);
    }

    /** Invitations may only be issued while an application can still run. */
    private void requireInvitable(Application application) {
        if (application.getStatus() == ApplicationStatus.WITHDRAWN
                || application.getStatus() == ApplicationStatus.ACCEPTED) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "A " + application.getStatus().name().toLowerCase(Locale.ROOT)
                            + " application cannot be invited.");
        }
    }

    /** Resend/revoke only make sense on the application's current invitation. */
    private void requireLatest(Invitation invitation) {
        Long latestId = invitationRepository
                .findFirstByApplicationIdOrderByIdDesc(invitation.getApplicationId())
                .map(Invitation::getId).orElse(null);
        if (!Objects.equals(latestId, invitation.getId())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.INVITATION_NOT_ACTIVE,
                    "A newer invitation already replaces this one.");
        }
    }

    private Invitation requireInvitation(String publicId, Long orgId) {
        return invitationRepository.findByPublicIdAndOrgId(publicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The invitation does not exist in this organization."));
    }

    /** Unknown token → 404 with a deliberately unrevealing message. */
    private Invitation requireByToken(String rawToken) {
        return invitationRepository.findByTokenHash(InvitationTokens.hash(rawToken))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "That invitation is not available."));
    }

    private Application requireApplicationById(Long applicationId) {
        return applicationRepository.findById(applicationId)
                .orElseThrow(() -> new IllegalStateException("Invitation without application."));
    }

    private Candidate requireCandidateById(Long candidateId) {
        return candidateRepository.findById(candidateId)
                .orElseThrow(() -> new IllegalStateException("Application without candidate."));
    }

    private Job requireJobById(Long jobId) {
        return jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalStateException("Application without job."));
    }

    /** Safe pipeline preview: step count + total timed duration only. */
    private InvitationPublicResponse.AssessmentPreview assessmentPreview(Job job) {
        return pipelineRepository.findByJobIdAndOrgId(job.getId(), job.getOrgId())
                .map(pipeline -> pipeline.getActiveVersionId())
                .map(versionId -> {
                    List<PipelineStep> steps =
                            pipelineStepRepository.findByPipelineVersionIdOrderByOrderIdxAsc(versionId);
                    if (steps.isEmpty()) {
                        return null;
                    }
                    int total = steps.stream()
                            .map(PipelineStep::getDurationSec)
                            .filter(Objects::nonNull)
                            .mapToInt(Integer::intValue)
                            .sum();
                    return new InvitationPublicResponse.AssessmentPreview(
                            steps.size(), total > 0 ? total : null);
                })
                .orElse(null);
    }

    private InvitationResponse toResponse(Invitation invitation, Application application,
            String invitationUrl) {
        return new InvitationResponse(
                invitation.getPublicId(),
                application.getPublicId(),
                invitation.effectiveStatus(LocalDateTime.now(clock)),
                invitation.getExpiresAt(),
                invitation.getSentAt(),
                invitation.getOpenedAt(),
                invitation.getConsumedAt(),
                invitation.getRevokedAt(),
                invitation.getCreatedAt(),
                invitationUrl);
    }
}
