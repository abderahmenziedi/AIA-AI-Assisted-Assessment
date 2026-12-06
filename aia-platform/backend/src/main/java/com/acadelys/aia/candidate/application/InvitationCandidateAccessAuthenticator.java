package com.acadelys.aia.candidate.application;

import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.candidate.domain.InvitationStatus;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.candidate.infrastructure.InvitationRepository;
import com.acadelys.aia.common.security.port.CandidateAccessAuthenticator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invitation-token implementation of {@link CandidateAccessAuthenticator}.
 *
 * <p>Mirrors the rules the public assessment runtime applies: the invitation
 * must be CONSUMED (accepted) and its application still ACCEPTED.</p>
 */
@Component
public class InvitationCandidateAccessAuthenticator implements CandidateAccessAuthenticator {

    private final InvitationRepository invitationRepository;
    private final ApplicationRepository applicationRepository;
    private final Clock clock;

    public InvitationCandidateAccessAuthenticator(InvitationRepository invitationRepository,
            ApplicationRepository applicationRepository, Clock clock) {
        this.invitationRepository = invitationRepository;
        this.applicationRepository = applicationRepository;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CandidateAccess> authenticate(String rawInvitationToken) {
        if (rawInvitationToken == null || rawInvitationToken.isBlank()) {
            return Optional.empty();
        }
        return invitationRepository.findByTokenHash(InvitationTokens.hash(rawInvitationToken.trim()))
                .filter(invitation -> invitation.effectiveStatus(LocalDateTime.now(clock))
                        == InvitationStatus.CONSUMED)
                .flatMap(this::toAccess);
    }

    private Optional<CandidateAccess> toAccess(Invitation invitation) {
        return applicationRepository.findById(invitation.getApplicationId())
                .filter(application -> application.getStatus() == ApplicationStatus.ACCEPTED)
                .map(Application::getCandidateId)
                .map(candidateId -> new CandidateAccess(candidateId, invitation.getApplicationId()));
    }
}
