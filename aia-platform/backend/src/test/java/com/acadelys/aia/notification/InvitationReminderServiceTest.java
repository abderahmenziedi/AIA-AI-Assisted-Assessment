package com.acadelys.aia.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acadelys.aia.candidate.application.InvitationNotificationPort;
import com.acadelys.aia.candidate.application.InvitationNotificationPort.InvitationDelivery;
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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The relance sweep (B3): reissues a fresh single-use token whenever an
 * unopened invitation is due, honours the reminder budget, records the
 * reminder on the superseded row and audits the reissue. Skips anything no
 * longer invitable or superseded.
 */
class InvitationReminderServiceTest {

    private static final Instant NOW_INSTANT = Instant.parse("2026-09-12T09:00:00Z");
    private static final LocalDateTime NOW = LocalDateTime.ofInstant(NOW_INSTANT, ZoneOffset.UTC);

    private InvitationRepository invitationRepository;
    private ApplicationRepository applicationRepository;
    private CandidateRepository candidateRepository;
    private JobRepository jobRepository;
    private OrganizationRepository organizationRepository;
    private InvitationNotificationPort notificationPort;
    private AuditService auditService;

    private InvitationReminderService service;

    @BeforeEach
    void setUp() {
        invitationRepository = mock(InvitationRepository.class);
        applicationRepository = mock(ApplicationRepository.class);
        candidateRepository = mock(CandidateRepository.class);
        jobRepository = mock(JobRepository.class);
        organizationRepository = mock(OrganizationRepository.class);
        notificationPort = mock(InvitationNotificationPort.class);
        auditService = mock(AuditService.class);
        service = new InvitationReminderService(invitationRepository, applicationRepository,
                candidateRepository, jobRepository, organizationRepository, notificationPort,
                auditService, mail("no-reply@acadelys.local"),
                new ReminderProperties(true, 2, 24, 24),
                Clock.fixed(NOW_INSTANT, ZoneOffset.UTC), "http://localhost:4200/");
        when(invitationRepository.findPendingFirstReminders(any(), any(), anyInt(),
                any(LocalDateTime.class)))
                .thenReturn(List.of());
        when(invitationRepository.findPendingRepeatReminders(any(), any(), anyInt(),
                any(LocalDateTime.class)))
                .thenReturn(List.of());
    }

    @Test
    void reissuesFreshTokenWhenFirstReminderIsDue() {
        Invitation previous = invitation("inv-1", NOW.minusDays(7), NOW.plusDays(3));
        previous.markSent(NOW.minusDays(7));
        wireDelivery(previous);
        when(invitationRepository.findPendingFirstReminders(any(), any(), anyInt(),
                any(LocalDateTime.class)))
                .thenReturn(List.of(previous));
        when(invitationRepository.findFirstByApplicationIdOrderByIdDesc(anyLong()))
                .thenReturn(Optional.of(previous));

        service.scanDueReminders();

        ArgumentCaptor<InvitationDelivery> delivery =
                ArgumentCaptor.forClass(InvitationDelivery.class);
        verify(notificationPort).deliver(delivery.capture());
        assertThat(delivery.getValue().candidateEmail()).isEqualTo("ada@example.com");
        assertThat(delivery.getValue().invitationUrl())
                .startsWith("http://localhost:4200/candidate/invitations/");

        ArgumentCaptor<Invitation> saved = ArgumentCaptor.forClass(Invitation.class);
        verify(invitationRepository).save(saved.capture());
        Invitation fresh = saved.getValue();
        assertThat(fresh.getStatus()).isEqualTo(InvitationStatus.SENT);
        assertThat(fresh.getApplicationId()).isEqualTo(previous.getApplicationId());
        assertThat(fresh.getExpiresAt()).isEqualTo(NOW.plusDays(10));

        // Budget survives the reissue: the fresh token must keep the
        // cumulative reminder count, or the max cap would never bind.
        assertThat(fresh.getReminderCount()).isEqualTo(1);

        // The superseded row records the reminder, then dies.
        assertThat(previous.getReminderCount()).isEqualTo(1);
        assertThat(previous.getLastReminderAt()).isEqualTo(NOW);
        assertThat(previous.getStatus()).isEqualTo(InvitationStatus.REVOKED);
        assertThat(previous.getRevokedAt()).isEqualTo(NOW);

        verify(auditService).recordEntityEvent(eq(AuditActions.INVITATION_REMINDED), eq(null),
                eq(42L), eq("INVITATION"), eq(fresh.getPublicId()), any());
    }

    @Test
    void sendsRepeatReminderWhenIntervalElapsed() {
Invitation previous = invitation("inv-1", NOW.minusDays(7), NOW.plusDays(3));
        previous.markSent(NOW.minusDays(7));
        previous.recordReminder(NOW.minusHours(25)); // second cycle, interval 24h
        wireDelivery(previous);
        when(invitationRepository.findPendingRepeatReminders(any(), any(), anyInt(),
                any(LocalDateTime.class)))
                .thenReturn(List.of(previous));
        when(invitationRepository.findFirstByApplicationIdOrderByIdDesc(anyLong()))
                .thenReturn(Optional.of(previous));

        service.scanDueReminders();

        verify(notificationPort).deliver(any(InvitationDelivery.class));
        assertThat(previous.getReminderCount()).isEqualTo(2);
    }

    @Test
    void noOpWhenMailOrRemindersAreDisabled() {
        service = new InvitationReminderService(invitationRepository, applicationRepository,
                candidateRepository, jobRepository, organizationRepository, notificationPort,
                auditService, disabledMail("no-reply@acadelys.local"),
                new ReminderProperties(true, 2, 24, 24),
                Clock.fixed(NOW_INSTANT, ZoneOffset.UTC), "http://localhost:4200/");

        service.scanDueReminders();

        verify(notificationPort, never()).deliver(any(InvitationDelivery.class));
    }

    @Test
    void skipsSupersededInvitation() {
        Invitation previous = invitation("inv-1", NOW.minusDays(7), NOW.plusDays(3));
        previous.markSent(NOW.minusDays(7));
        Invitation newer = Invitation.create("inv-new", 42L, previous.getApplicationId(),
                InvitationTokens.hash("new-token"), NOW.plusDays(3), 7L, NOW.minusMinutes(1));
        ReflectionTestUtils.setField(newer, "id", 2L);
        when(invitationRepository.findPendingFirstReminders(any(), any(), anyInt(),
                any(LocalDateTime.class)))
                .thenReturn(List.of(previous));
        when(invitationRepository.findFirstByApplicationIdOrderByIdDesc(anyLong()))
                .thenReturn(Optional.of(newer));

        service.scanDueReminders();

        verify(notificationPort, never()).deliver(any(InvitationDelivery.class));
    }

    @Test
    void skipsApplicationsThatCanNoLongerBeInvited() {
        Application accepted = mock(Application.class);
        when(accepted.getStatus()).thenReturn(ApplicationStatus.ACCEPTED);
        when(applicationRepository.findById(anyLong())).thenReturn(Optional.of(accepted));
        Invitation previous = invitation("inv-1", NOW.minusDays(7), NOW.plusDays(3));
        previous.markSent(NOW.minusDays(7));
        when(invitationRepository.findPendingFirstReminders(any(), any(), anyInt(),
                any(LocalDateTime.class)))
                .thenReturn(List.of(previous));

        service.scanDueReminders();

        verify(notificationPort, never()).deliver(any(InvitationDelivery.class));
    }

    private static Invitation invitation(String publicId, LocalDateTime createdAt,
            LocalDateTime expiresAt) {
        Invitation invitation = Invitation.create(publicId, 42L, 5L,
                InvitationTokens.hash("raw-" + publicId), expiresAt, 7L, createdAt);
        ReflectionTestUtils.setField(invitation, "id", 1L);
        return invitation;
    }

    private void wireDelivery(Invitation previous) {
        Application application = mock(Application.class);
        when(application.getStatus()).thenReturn(ApplicationStatus.INVITED);
        when(application.getCandidateId()).thenReturn(11L);
        when(application.getJobId()).thenReturn(22L);
        when(application.getPublicId()).thenReturn("app-1");
        when(applicationRepository.findById(anyLong())).thenReturn(Optional.of(application));

        Candidate candidate = mock(Candidate.class);
        when(candidate.getEmail()).thenReturn("ada@example.com");
        when(candidate.getFullName()).thenReturn("Ada Lovelace");
        when(candidateRepository.findById(anyLong())).thenReturn(Optional.of(candidate));

        Job job = mock(Job.class);
        when(job.getTitle()).thenReturn("Full-Stack Engineer");
        when(jobRepository.findById(anyLong())).thenReturn(Optional.of(job));

        Organization organization = mock(Organization.class);
        when(organization.getName()).thenReturn("Acme");
        when(organizationRepository.findById(anyLong())).thenReturn(Optional.of(organization));
    }

    private static MailProperties mail(String from) {
        return new MailProperties(true, from, "smtp.example.com", 587, "u", "p", true, true);
    }

    private static MailProperties disabledMail(String from) {
        return new MailProperties(false, from, "", 587, "", "", true, true);
    }
}