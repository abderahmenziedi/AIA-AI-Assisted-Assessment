package com.acadelys.aia.candidate.api.dto;

/**
 * Acceptance confirmation. The invitation token itself was the credential —
 * no candidate account or password is created (§16/§17 of the phase brief).
 *
 * @param jobTitle         role the candidate is now confirmed for
 * @param organizationName inviting organization display name
 * @param assessmentReady  whether an assessment session was created (the
 *                         job has an active pipeline); when true the
 *                         candidate can proceed to the session runtime
 *                         with the same token
 */
public record AcceptInvitationResponse(String jobTitle, String organizationName,
        boolean assessmentReady) {
}
