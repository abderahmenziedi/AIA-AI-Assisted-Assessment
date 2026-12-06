package com.acadelys.aia.candidate.application;

import com.acadelys.aia.candidate.api.dto.ApplicationResponse;
import com.acadelys.aia.candidate.api.dto.CreateApplicationRequest;
import com.acadelys.aia.candidate.api.dto.JobApplicationCountResponse;
import com.acadelys.aia.candidate.api.dto.UpdateApplicationRequest;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.ApplicationSource;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.candidate.domain.InvitationStatus;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.candidate.infrastructure.ApplicationWithCandidate;
import com.acadelys.aia.candidate.infrastructure.CandidateRepository;
import com.acadelys.aia.candidate.infrastructure.InvitationRepository;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.web.PageResponse;
import com.acadelys.aia.job.application.JobService;
import com.acadelys.aia.job.domain.Job;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.JpaSort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application use cases. The single creation path is "add candidate to this
 * job": it normalizes the email, reuses or creates the global candidate and
 * creates the org-scoped application in one transaction. Tenant scoping is
 * structural — org id always comes from the validated {@link CurrentContext}.
 */
@Service
public class ApplicationService {

    /** Sort keys accepted by the job candidate list (whitelist). */
    private static final Map<String, String> SORT_WHITELIST = Map.of(
            "createdAt", "a.createdAt",
            "updatedAt", "a.updatedAt",
            "candidateName", "c.fullName");

    private static final Set<String> INVITATION_FILTERS =
            Set.of("ACTIVE", "CONSUMED", "EXPIRED", "REVOKED", "NONE");

    private static final Set<InvitationStatus> ACTIVE_INVITATION_STATUSES =
            Set.of(InvitationStatus.PENDING, InvitationStatus.SENT, InvitationStatus.OPENED);

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_COUNT_JOBS = 100;

    private final ApplicationRepository applicationRepository;
    private final CandidateRepository candidateRepository;
    private final InvitationRepository invitationRepository;
    private final ApplicationAssembler assembler;
    private final JobService jobService;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    public ApplicationService(ApplicationRepository applicationRepository,
            CandidateRepository candidateRepository, InvitationRepository invitationRepository,
            ApplicationAssembler assembler, JobService jobService, AuditService auditService,
            CurrentContext currentContext, Clock clock) {
        this.applicationRepository = applicationRepository;
        this.candidateRepository = candidateRepository;
        this.invitationRepository = invitationRepository;
        this.assembler = assembler;
        this.jobService = jobService;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /**
     * Adds a candidate to a job. The email decides identity: an unknown
     * (normalized) email creates the global candidate record; a known one
     * reuses it without overwriting the stored name — no fuzzy merging.
     * One application per (job, candidate); duplicates are rejected.
     */
    @Transactional
    public ApplicationResponse create(String jobPublicId, CreateApplicationRequest request) {
        Long orgId = currentContext.requireOrganization().orgId();
        Long userId = currentContext.requireUser().id();
        Job job = jobService.requireJob(jobPublicId);
        job.requireNotArchived();

        LocalDateTime now = LocalDateTime.now(clock);
        Candidate candidate = findOrCreateCandidate(request, userId, orgId, now);

        applicationRepository.findByJobIdAndCandidateId(job.getId(), candidate.getId())
                .ifPresent(existing -> {
                    throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.APPLICATION_EXISTS,
                            "This candidate already has an application for this job.");
                });

        Application application = applicationRepository.save(Application.create(
                UlidCreator.getUlid().toString(), orgId, job.getId(), candidate.getId(),
                ApplicationSource.RECRUITER, now));

        auditService.recordEntityEvent(AuditActions.APPLICATION_CREATED, userId, orgId,
                "APPLICATION", application.getPublicId(),
                Map.of("job", job.getPublicId(), "candidate", candidate.getPublicId()));

        return assembler.toResponse(application, candidate, job, null, now);
    }

    @Transactional(readOnly = true)
    public PageResponse<ApplicationResponse> listByJob(String jobPublicId, int page, int size,
            String sort, String direction, ApplicationStatus status, String invitation, String search) {
        Long orgId = currentContext.requireOrganization().orgId();
        Job job = jobService.requireJob(jobPublicId);

        String invitationFilter = normalizeInvitationFilter(invitation);
        Pageable pageable = PageRequest.of(Math.max(page, 0), clampSize(size), buildSort(sort, direction));
        Page<ApplicationWithCandidate> rows = applicationRepository.searchByJob(orgId, job.getId(),
                status, CandidateService.likePattern(search), invitationFilter,
                ACTIVE_INVITATION_STATUSES, LocalDateTime.now(clock), pageable);

        Map<Long, Invitation> invitations = rows.isEmpty() ? Map.of()
                : invitationRepository.findLatestByApplicationIds(
                        rows.getContent().stream().map(row -> row.application().getId()).toList())
                        .stream()
                        .collect(Collectors.toMap(Invitation::getApplicationId, Function.identity()));

        LocalDateTime now = LocalDateTime.now(clock);
        return PageResponse.of(rows.map(row -> assembler.toResponse(row.application(),
                row.candidate(), job, invitations.get(row.application().getId()), now)));
    }

    @Transactional(readOnly = true)
    public ApplicationResponse get(String applicationPublicId) {
        Application application = requireApplication(applicationPublicId);
        return assembler.toResponses(List.of(application), candidatesOf(application)).get(0);
    }

    /**
     * Recruiter status change — only WITHDRAWN (close) and APPLIED (reopen)
     * are settable here; INVITED/ACCEPTED belong to the invitation flow.
     * Withdrawing also revokes the active invitation so its token dies
     * immediately.
     */
    @Transactional
    public ApplicationResponse changeStatus(String applicationPublicId, UpdateApplicationRequest request) {
        if (request.status() != ApplicationStatus.WITHDRAWN
                && request.status() != ApplicationStatus.APPLIED) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.INVALID_STATUS_TRANSITION,
                    "Only WITHDRAWN and APPLIED can be set directly; invitations drive the other states.");
        }
        Long userId = currentContext.requireUser().id();
        Application application = requireApplication(applicationPublicId);
        ApplicationStatus from = application.getStatus();
        if (request.status() == ApplicationStatus.APPLIED && from != ApplicationStatus.WITHDRAWN) {
            // Reopen is only meaningful from WITHDRAWN; INVITED→APPLIED is
            // reserved for the invitation revoke flow.
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.INVALID_STATUS_TRANSITION,
                    "Only a withdrawn application can be reopened.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        application.transitionTo(request.status(), now);

        if (request.status() == ApplicationStatus.WITHDRAWN) {
            invitationRepository.findFirstByApplicationIdOrderByIdDesc(application.getId())
                    .filter(current -> current.getStatus().isActive())
                    .ifPresent(current -> {
                        current.revoke(now);
                        auditService.recordEntityEvent(AuditActions.INVITATION_REVOKED, userId,
                                application.getOrgId(), "INVITATION", current.getPublicId(),
                                Map.of("reason", "application_withdrawn"));
                    });
        }

        auditService.recordEntityEvent(AuditActions.APPLICATION_STATUS_CHANGED, userId,
                application.getOrgId(), "APPLICATION", application.getPublicId(),
                Map.of("from", from.name(), "to", request.status().name()));

        return assembler.toResponses(List.of(application), candidatesOf(application)).get(0);
    }

    /** Real application counts for job lists/workspaces (batch, org-scoped). */
    @Transactional(readOnly = true)
    public List<JobApplicationCountResponse> countByJobs(List<String> jobPublicIds) {
        Long orgId = currentContext.requireOrganization().orgId();
        if (jobPublicIds.isEmpty() || jobPublicIds.size() > MAX_COUNT_JOBS) {
            return List.of();
        }
        return applicationRepository.countByJobPublicIds(orgId, jobPublicIds).stream()
                .map(count -> new JobApplicationCountResponse(count.jobPublicId(), count.count()))
                .toList();
    }

    /** Org-scoped lookup shared with the invitation service. */
    @Transactional(readOnly = true)
    public Application requireApplication(String applicationPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        return applicationRepository.findByPublicIdAndOrgId(applicationPublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The application does not exist in this organization."));
    }

    /** Internal lookup by identifier, tenant-agnostic (caller scopes access). */
    public Application requireApplicationById(Long applicationId) {
        return applicationRepository.findById(applicationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The application does not exist."));
    }

    private Candidate findOrCreateCandidate(CreateApplicationRequest request, Long userId,
            Long orgId, LocalDateTime now) {
        String email = Candidate.normalizeEmail(request.email());
        return candidateRepository.findByEmail(email).orElseGet(() -> {
            Candidate created = candidateRepository.save(Candidate.create(
                    UlidCreator.getUlid().toString(), email, request.fullName().trim(),
                    normalize(request.phone()), now));
            auditService.recordEntityEvent(AuditActions.CANDIDATE_CREATED, userId, orgId,
                    "CANDIDATE", created.getPublicId(), Map.of());
            return created;
        });
    }

    private Map<Long, Candidate> candidatesOf(Application application) {
        return candidateRepository.findById(application.getCandidateId())
                .map(candidate -> Map.of(candidate.getId(), candidate))
                .orElse(Map.of());
    }

    private static String normalizeInvitationFilter(String invitation) {
        if (invitation == null || invitation.isBlank()) {
            return null;
        }
        String normalized = invitation.trim().toUpperCase(java.util.Locale.ROOT);
        if (!INVITATION_FILTERS.contains(normalized)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    "invitation must be one of ACTIVE, CONSUMED, EXPIRED, REVOKED, NONE.");
        }
        return normalized;
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static int clampSize(int size) {
        return Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    }

    private static Sort buildSort(String sort, String direction) {
        // JpaSort.unsafe keeps the whitelisted alias paths verbatim; the
        // unsafe flag must be set at construction (ascending()/descending()
        // would downgrade the orders to validated ones and break aliases).
        String path = SORT_WHITELIST.getOrDefault(sort, "a.createdAt");
        Sort.Direction dir = "asc".equalsIgnoreCase(direction) ? Sort.Direction.ASC : Sort.Direction.DESC;
        // id tiebreaker keeps pagination deterministic for equal sort values.
        return JpaSort.unsafe(dir, path).and(JpaSort.unsafe(Sort.Direction.DESC, "a.id"));
    }
}
