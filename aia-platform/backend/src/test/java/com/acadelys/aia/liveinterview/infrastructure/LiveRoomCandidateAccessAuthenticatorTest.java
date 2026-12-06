package com.acadelys.aia.liveinterview.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.acadelys.aia.candidate.application.InvitationCandidateAccessAuthenticator;
import com.acadelys.aia.candidate.application.InvitationTokens;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.common.security.port.CandidateAccessAuthenticator.CandidateAccess;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.domain.LiveInterviewStatus;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LiveRoomCandidateAccessAuthenticatorTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 10, 10, 0);
    private static final Clock CLOCK = Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC);

    private InvitationCandidateAccessAuthenticator invitations;
    private LiveInterviewRepository interviews;
    private ApplicationRepository applications;
    private LiveRoomCandidateAccessAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        invitations = mock(InvitationCandidateAccessAuthenticator.class);
        interviews = mock(LiveInterviewRepository.class);
        applications = mock(ApplicationRepository.class);
        authenticator = new LiveRoomCandidateAccessAuthenticator(invitations, interviews, applications, CLOCK);
    }

    @Test
    void invitationTokenIsAcceptedFirst() {
        CandidateAccess access = new CandidateAccess(7L, 11L);
        when(invitations.authenticate("invite-token")).thenReturn(Optional.of(access));

        assertThat(authenticator.authenticate("invite-token")).contains(access);
        verifyNoInteractions(interviews);
    }

    @Test
    void unknownTokenIsRejected() {
        when(invitations.authenticate(anyString())).thenReturn(Optional.empty());
        when(interviews.findByRoomLinkHash(anyString())).thenReturn(Optional.empty());

        assertThat(authenticator.authenticate("nope")).isEmpty();
    }

    @Test
    void activeRoomLinkResolvesToTheCandidateOfTheApplication() {
        String raw = InvitationTokens.generate();
        LiveInterview interview = openInterview();
        interview.attachRoomLink(InvitationTokens.hash(raw), NOW.plusHours(2));
        Application application = mock(Application.class);
        when(application.getId()).thenReturn(21L);
        when(application.getCandidateId()).thenReturn(7L);
        when(invitations.authenticate(raw)).thenReturn(Optional.empty());
        when(interviews.findByRoomLinkHash(InvitationTokens.hash(raw))).thenReturn(Optional.of(interview));
        when(applications.findById(interview.getApplicationId())).thenReturn(Optional.of(application));

        assertThat(authenticator.authenticate(raw)).contains(new CandidateAccess(7L, 21L));
    }

    @Test
    void expiredRoomLinkIsRejected() {
        String raw = InvitationTokens.generate();
        LiveInterview interview = openInterview();
        interview.attachRoomLink(InvitationTokens.hash(raw), NOW.minusMinutes(1));
        when(invitations.authenticate(raw)).thenReturn(Optional.empty());
        when(interviews.findByRoomLinkHash(InvitationTokens.hash(raw))).thenReturn(Optional.of(interview));

        assertThat(authenticator.authenticate(raw)).isEmpty();
    }

    @Test
    void roomLinkOfAFinishedInterviewIsRejected() {
        String raw = InvitationTokens.generate();
        LiveInterview interview = openInterview();
        interview.attachRoomLink(InvitationTokens.hash(raw), NOW.plusHours(2));
        interview.transitionTo(LiveInterviewStatus.LIVE, NOW);
        interview.transitionTo(LiveInterviewStatus.COMPLETED, NOW);
        when(invitations.authenticate(raw)).thenReturn(Optional.empty());
        when(interviews.findByRoomLinkHash(InvitationTokens.hash(raw))).thenReturn(Optional.of(interview));

        assertThat(authenticator.authenticate(raw)).isEmpty();
    }

    /** An interview in the lobby, as seen by a candidate after the recruiter opened it. */
    private static LiveInterview openInterview() {
        LiveInterview interview = LiveInterview.create("01TESTROOM0000000000000000", 1L, 5L, null, 2L,
                NOW, 30, NOW.minusHours(1));
        interview.transitionTo(LiveInterviewStatus.LOBBY, NOW);
        return interview;
    }
}
