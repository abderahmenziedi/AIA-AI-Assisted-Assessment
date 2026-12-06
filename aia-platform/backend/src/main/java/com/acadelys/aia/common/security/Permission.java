package com.acadelys.aia.common.security;

/**
 * Code-defined permission catalog (architecture doc §9).
 *
 * <p>Authorization decisions are expressed against permissions, never against
 * role names ({@code if role == ADMIN} is forbidden). Roles are persisted data
 * that map to a set of these permissions; the database stores the stable
 * {@link #name()} strings (seeded in {@code V2__identity_and_organization.sql}).</p>
 *
 * <p>Permissions for future modules (jobs, questions, sessions, reports…) are
 * declared now so the RBAC infrastructure is ready, but no business endpoint
 * uses them yet.</p>
 */
public enum Permission {

    ORGANIZATION_READ,
    ORGANIZATION_MANAGE,

    MEMBER_READ,
    MEMBER_MANAGE,

    JOB_READ,
    JOB_CREATE,
    JOB_UPDATE,
    JOB_DELETE,

    PIPELINE_READ,
    PIPELINE_MANAGE,

    QUESTION_READ,
    QUESTION_MANAGE,

    CANDIDATE_READ,
    CANDIDATE_MANAGE,

    SESSION_READ,
    SESSION_MANAGE,

    INTERVIEW_RUN,
    INTERVIEW_EVALUATE,

    SCORE_READ,
    SCORE_CALCULATE,
    SCORE_RECALCULATE,
    SCORE_REVIEW,
    SCORE_OVERRIDE,

    APPLICATION_NOTE_READ,
    APPLICATION_NOTE_WRITE,
    DECISION_MAKE,

    REPORT_READ,
    REPORT_EXPORT,

    INTEGRITY_REVIEW,
    AUDIT_READ,

    AI_ASSIST_USE,

    // Live interview (phase P14)
    LIVE_INTERVIEW_CREATE,
    LIVE_INTERVIEW_READ,
    LIVE_INTERVIEW_MANAGE,
    LIVE_INTERVIEW_EVALUATE
}
