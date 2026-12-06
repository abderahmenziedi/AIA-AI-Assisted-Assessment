package com.acadelys.aia.candidate.application;

import com.acadelys.aia.candidate.api.dto.ApplicationResponse;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.candidate.infrastructure.InvitationRepository;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.infrastructure.JobRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Builds {@link ApplicationResponse} shapes with batched lookups (no N+1):
 * candidates, jobs and the current invitation of each application are each
 * loaded in one round-trip. Invitation statuses are reported as effective —
 * an overdue active invitation reads EXPIRED without waiting for the lazy
 * transition.
 */
@Component
public class ApplicationAssembler {

    private final JobRepository jobRepository;
    private final InvitationRepository invitationRepository;
    private final Clock clock;

    public ApplicationAssembler(JobRepository jobRepository,
            InvitationRepository invitationRepository, Clock clock) {
        this.jobRepository = jobRepository;
        this.invitationRepository = invitationRepository;
        this.clock = clock;
    }

    /** Maps applications whose candidates are already loaded. */
    public List<ApplicationResponse> toResponses(List<Application> applications,
            Map<Long, Candidate> candidatesById) {
        if (applications.isEmpty()) {
            return List.of();
        }
        Map<Long, Job> jobs = jobRepository.findAllById(
                        applications.stream().map(Application::getJobId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Job::getId, Function.identity()));
        Map<Long, Invitation> invitations = invitationRepository.findLatestByApplicationIds(
                        applications.stream().map(Application::getId).toList())
                .stream().collect(Collectors.toMap(Invitation::getApplicationId, Function.identity()));

        LocalDateTime now = LocalDateTime.now(clock);
        return applications.stream()
                .map(application -> toResponse(application,
                        candidatesById.get(application.getCandidateId()),
                        jobs.get(application.getJobId()),
                        invitations.get(application.getId()),
                        now))
                .toList();
    }

    /** Maps one application with its already-loaded companions. */
    public ApplicationResponse toResponse(Application application, Candidate candidate, Job job,
            Invitation invitation, LocalDateTime now) {
        return new ApplicationResponse(
                application.getPublicId(),
                new ApplicationResponse.CandidateRef(
                        candidate.getPublicId(), candidate.getFullName(), candidate.getEmail()),
                new ApplicationResponse.JobRef(job.getPublicId(), job.getTitle()),
                application.getStatus(),
                application.getSource(),
                invitation == null ? null : new ApplicationResponse.InvitationSummary(
                        invitation.getPublicId(),
                        invitation.effectiveStatus(now),
                        invitation.getExpiresAt(),
                        invitation.getSentAt()),
                application.getCreatedAt(),
                application.getUpdatedAt());
    }
}
