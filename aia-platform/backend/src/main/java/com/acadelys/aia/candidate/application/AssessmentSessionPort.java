package com.acadelys.aia.candidate.application;

import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.Invitation;

/**
 * Outbound port of the candidate module towards the assessment session
 * engine. Defined here (and implemented by the session module) so the
 * dependency arrow points session → candidate only — the invitation
 * lifecycle never imports session internals.
 */
public interface AssessmentSessionPort {

    /**
     * Called inside the invitation-acceptance transaction, after the
     * token was atomically consumed and the application transitioned to
     * ACCEPTED. Creates the assessment session snapshot when the job has
     * an active pipeline version.
     *
     * @return true when a session exists for the application afterwards
     *         (created now or already present), false when no assessment
     *         is configured yet
     */
    boolean onInvitationAccepted(Application application, Invitation invitation);
}
