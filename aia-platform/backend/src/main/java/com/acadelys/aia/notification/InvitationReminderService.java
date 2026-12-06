package com.acadelys.aia.notification;

import com.acadelys.aia.candidate.application.InvitationNotificationPort;
import com.acadelys.aia.candidate.application.InvitationTokens;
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
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.organization.domain.Organization;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Background relance of unopened invitations (B3).
 *
 * <p>The raw token is only ever hashed, so a reminder cannot simply resend
 * the previous link. Instead it follows resend policy A: the stale
 * invitation is recorded and revoked, a fresh single-use token is issued
 * for the same application and expiry horizon, and the new link is
 * delivered through {@code InvitationNotificationPort} (SMTP when mail is
 * on). Each relance therefore mails a working link.</p>
 *
 * <p>Guards: invitations whose application is no longer invitable, or that
 * are no longer the latest invitation of their application (a recruiter
 * resend won the race), are skipped. A failed cycle is logged and retried
 * on the next tick; the whole sweep runs in one transaction so a mid-batch
 * failure rolls back every relance of that tick.</p>
 */
@Component
public class InvitationReminderService {

    private static final Logger log = LoggerFactory.getLogger(InvitationReminderService.class);

    /** Already dispatched but never opened — the only remindable states. */
    private static final Set<InvitationStatus> REMINDABLE =
            Set.of(InvitationStatus.PENDING, InvitationStatus.SENT);

    private final InvitationRepository invitationRepository;
    private final ApplicationRepository applicationRepository;
    private final CandidateRepository candidateRepository;
    private final JobRepository jobRepository;
    private final OrganizationRepository organizationRepository;
    private final InvitationNotificationPort notificationPort;
    private final AuditService auditService;
    private final MailProperties mailProperties;
    private final ReminderProperties reminderProperties;
    private final Clock clock;
    private final String publicBaseUrl;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public InvitationReminderService(InvitationRepository invitationRepository,
            ApplicationRepository applicationRepository, CandidateRepository candidateRepository,
            JobRepository jobRepository, OrganizationRepository organizationRepository,
            InvitationNotificationPort notificationPort, AuditService auditService,
            MailProperties mailProperties, ReminderProperties reminderProperties, Clock clock,
            @Value("${aia.public-base-url}") String publicBaseUrl) {
        this.invitationRepository = invitationRepository;
        this.applicationRepository = applicationRepository;
        this.candidateRepository = candidateRepository;
        this.jobRepository = jobRepository;
        this.organizationRepository = organizationRepository;
        this.notificationPort = notificationPort;
        this.auditService = auditService;
        this.mailProperties = mailProperties;
        this.reminderProperties = reminderProperties;
        this.clock = clock;
        this.publicBaseUrl = publicBaseUrl.endsWith("/")
                ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
    }

    @Scheduled(fixedDelayString = "${aia.invitations.reminder.scan-delay-ms:3600000}")
    @Transactional
    public void scanDueReminders() {
        if (!mailProperties.enabled() || !reminderProperties.enabled()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        int max = reminderProperties.max();

        List<Invitation> due = new ArrayList<>();
        due.addAll(invitationRepository.findPendingFirstReminders(REMINDABLE, now, max,
                now.minusHours(reminderProperties.firstAfterHours())));
        due.addAll(invitationRepository.findPendingRepeatReminders(REMINDABLE, now, max,
                now.minusHours(reminderProperties.intervalHours())));
        if (due.isEmpty()) {
            return;
        }

        Set<Long> processed = new HashSet<>();
        int issued = 0;
        for (Invitation previous : due) {
            if (processed.add(previous.getId()) && remind(previous, now)) {
                issued++;
            }
        }
        if (issued > 0) {
            log.info("Reminder sweep issued {} relance(s) ({} due).", issued, due.size());
        }
    }

    /** Replaces one stale invitation with a fresh token; false when skipped. */
    private boolean remind(Invitation previous, LocalDateTime now) {
        Application application = applicationRepository.findById(previous.getApplicationId())
                .orElse(null);
        if (application == null) {
            log.warn("Reminder skipped: invitation {} lost its application.",
                    previous.getPublicId());
            return false;
        }
        if (application.getStatus() == ApplicationStatus.WITHDRAWN
                || application.getStatus() == ApplicationStatus.ACCEPTED) {
            log.info("Reminder skipped for {}: application {} is {}.",
                    previous.getPublicId(), application.getPublicId(), application.getStatus());
            return false;
        }
        if (!isLatest(previous)) {
            log.info("Reminder skipped for {}: superseded by a newer invitation.",
                    previous.getPublicId());
            return false;
        }
        if (previous.isExpired(now)) {
            previous.expire(now);
            return false;
        }
        if (!previous.getStatus().isActive()) {
            return false;
        }

        Candidate candidate = candidateRepository.findById(application.getCandidateId())
                .orElse(null);
        Job job = jobRepository.findById(application.getJobId()).orElse(null);
        if (candidate == null || job == null) {
            log.warn("Reminder skipped: invitation {} references a missing candidate or job.",
                    previous.getPublicId());
            return false;
        }
        Organization organization = organizationRepository.findById(previous.getOrgId())
                .orElse(null);

        previous.recordReminder(now);

        int expiryDays = Math.max(1,
                (int) Duration.between(previous.getCreatedAt(), previous.getExpiresAt()).toDays());
        String rawToken = InvitationTokens.generate();
        Invitation fresh = Invitation.create(UlidCreator.getUlid().toString(),
                previous.getOrgId(), previous.getApplicationId(),
                InvitationTokens.hash(rawToken), now.plusDays(expiryDays),
                previous.getCreatedBy(), now, previous.getReminderCount());

        notificationPort.deliver(new InvitationNotificationPort.InvitationDelivery(
                candidate.getEmail(), candidate.getFullName(), job.getTitle(),
                organization == null ? null : organization.getName(),
                publicBaseUrl + "/candidate/invitations/" + rawToken,
                fresh.getExpiresAt(), fresh.getPublicId()));

        previous.revoke(now);
        fresh.markSent(now);
        invitationRepository.save(fresh);

        auditService.recordEntityEvent(AuditActions.INVITATION_REMINDED, null,
                previous.getOrgId(), "INVITATION", fresh.getPublicId(), Map.of(
                        "replaces", previous.getPublicId(),
                        "reminder", previous.getReminderCount(),
                        "application", application.getPublicId(),
                        "expiresAt", fresh.getExpiresAt().toString()));
        log.info("Invitation {} relance #{} issued, replaces {} for {}.",
                fresh.getPublicId(), previous.getReminderCount(),
                previous.getPublicId(), candidate.getEmail());
        return true;
    }

    /** Only the application's current invitation may be replaced. */
    private boolean isLatest(Invitation previous) {
        Long latestId = invitationRepository
                .findFirstByApplicationIdOrderByIdDesc(previous.getApplicationId())
                .map(Invitation::getId).orElse(null);
        return latestId != null && latestId.equals(previous.getId());
    }
}