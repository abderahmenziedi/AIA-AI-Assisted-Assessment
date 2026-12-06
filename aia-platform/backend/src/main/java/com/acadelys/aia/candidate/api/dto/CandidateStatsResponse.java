package com.acadelys.aia.candidate.api.dto;

/**
 * Real, tenant-scoped candidate funnel numbers for the recruiter overview.
 * Assessment metrics are deliberately absent until the session engine
 * exists — no fake data.
 *
 * @param candidates           distinct candidates visible to the organization
 * @param pendingInvitations   active (unexpired, unconsumed) invitations
 * @param acceptedApplications applications whose invitation was accepted
 */
public record CandidateStatsResponse(long candidates, long pendingInvitations,
        long acceptedApplications) {
}
