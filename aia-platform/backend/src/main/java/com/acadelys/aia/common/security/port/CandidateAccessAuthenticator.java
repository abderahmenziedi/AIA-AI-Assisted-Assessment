package com.acadelys.aia.common.security.port;

import java.util.Optional;

/**
 * Resolves a candidate's single-use invitation token into the candidate and
 * application it belongs to.
 *
 * <p>Candidates hold no account, so the consumed invitation token is their
 * only credential. Implementations must accept only invitations that were
 * accepted and whose application is still ACCEPTED, and must answer unknown
 * or inactive tokens with {@link Optional#empty()} without existence hints.</p>
 */
public interface CandidateAccessAuthenticator {

    Optional<CandidateAccess> authenticate(String rawInvitationToken);

    /** Candidate and application resolved from a valid invitation token. */
    record CandidateAccess(Long candidateId, Long applicationId) {
    }
}
