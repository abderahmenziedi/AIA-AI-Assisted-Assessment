package com.acadelys.aia.liveinterview.infrastructure;

import com.acadelys.aia.candidate.application.InvitationCandidateAccessAuthenticator;
import com.acadelys.aia.candidate.application.InvitationTokens;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.common.security.port.CandidateAccessAuthenticator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves a candidate's token to their candidate identity, from either:
 * <ul>
 *   <li>the invitation token (accepted invitation, see {@link InvitationCandidateAccessAuthenticator}), or</li>
 *   <li>the live-room link sent when the lobby opens: valid only while the interview is active
 *       and before its link expiry.</li>
 * </ul>
 * This is the authenticator used by the candidate room endpoints and the WebSocket handshake.
 */
@Component
@Primary
public class LiveRoomCandidateAccessAuthenticator implements CandidateAccessAuthenticator {

    private final InvitationCandidateAccessAuthenticator invitations;
    private final LiveInterviewRepository interviews;
    private final ApplicationRepository applications;
    private final Clock clock;

    public LiveRoomCandidateAccessAuthenticator(InvitationCandidateAccessAuthenticator invitations,
            LiveInterviewRepository interviews, ApplicationRepository applications, Clock clock) {
        this.invitations = invitations;
        this.interviews = interviews;
        this.applications = applications;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CandidateAccess> authenticate(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        Optional<CandidateAccess> viaInvitation = invitations.authenticate(rawToken);
        if (viaInvitation.isPresent()) {
            return viaInvitation;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        return interviews.findByRoomLinkHash(InvitationTokens.hash(rawToken.trim()))
                .filter(interview -> interview.getStatus().isActive())
                .filter(interview -> interview.getRoomLinkExpiresAt() != null
                        && now.isBefore(interview.getRoomLinkExpiresAt()))
                .flatMap(interview -> applications.findById(interview.getApplicationId()))
                .map(application -> new CandidateAccess(application.getCandidateId(), application.getId()));
    }
}
