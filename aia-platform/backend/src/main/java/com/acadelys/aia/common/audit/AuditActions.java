package com.acadelys.aia.common.audit;

/**
 * Stable action names for security/audit events (architecture doc §18).
 */
public final class AuditActions {

    public static final String USER_REGISTERED = "USER_REGISTERED";
    public static final String LOGIN_SUCCESS = "LOGIN_SUCCESS";
    public static final String LOGIN_FAILURE = "LOGIN_FAILURE";
    public static final String LOGOUT = "LOGOUT";
    public static final String TOKEN_REFRESH = "TOKEN_REFRESH";
    public static final String TOKEN_REUSE_DETECTED = "TOKEN_REUSE_DETECTED";
    public static final String ACCOUNT_DISABLED = "ACCOUNT_DISABLED";
    public static final String ACCOUNT_SUSPENDED = "ACCOUNT_SUSPENDED";
    // SSO (B4). Provider metadata (provider/subject) only — identity payloads
    // and tokens are NEVER logged.
    public static final String SSO_REGISTERED = "SSO_REGISTERED";
    public static final String SSO_LOGIN_SUCCESS = "SSO_LOGIN_SUCCESS";
    public static final String SSO_LINKED = "SSO_LINKED";
    public static final String SSO_LINK_CONFLICT = "SSO_LINK_CONFLICT";
    public static final String SSO_FAILURE = "SSO_FAILURE";

    // Jobs & pipelines (phase P2)
    public static final String JOB_CREATED = "JOB_CREATED";
    public static final String JOB_UPDATED = "JOB_UPDATED";
    public static final String JOB_STATUS_CHANGED = "JOB_STATUS_CHANGED";
    public static final String JOB_ARCHIVED = "JOB_ARCHIVED";
    public static final String JOB_RESTORED = "JOB_RESTORED";
    public static final String PIPELINE_CREATED = "PIPELINE_CREATED";
    public static final String PIPELINE_DRAFT_SAVED = "PIPELINE_DRAFT_SAVED";
    public static final String PIPELINE_VERSION_CREATED = "PIPELINE_VERSION_CREATED";
    public static final String PIPELINE_ACTIVATED = "PIPELINE_ACTIVATED";
    public static final String PIPELINE_TEMPLATE_CREATED = "PIPELINE_TEMPLATE_CREATED";
    public static final String PIPELINE_TEMPLATE_DELETED = "PIPELINE_TEMPLATE_DELETED";

    // Question bank & skills (phase P3)
    public static final String QUESTION_CREATED = "QUESTION_CREATED";
    public static final String QUESTION_UPDATED = "QUESTION_UPDATED";
    public static final String QUESTION_VERSION_CREATED = "QUESTION_VERSION_CREATED";
    public static final String QUESTION_PUBLISHED = "QUESTION_PUBLISHED";
    public static final String QUESTION_ARCHIVED = "QUESTION_ARCHIVED";
    public static final String QUESTION_RESTORED = "QUESTION_RESTORED";
    public static final String SKILL_CREATED = "SKILL_CREATED";
    public static final String SKILL_UPDATED = "SKILL_UPDATED";
    public static final String SKILL_ARCHIVED = "SKILL_ARCHIVED";
    public static final String SKILL_RESTORED = "SKILL_RESTORED";
    public static final String QUESTION_BOUND_TO_PIPELINE = "QUESTION_BOUND_TO_PIPELINE";
    public static final String QUESTION_REMOVED_FROM_PIPELINE = "QUESTION_REMOVED_FROM_PIPELINE";

    // Candidates, applications & invitations (phase P6)
    public static final String CANDIDATE_CREATED = "CANDIDATE_CREATED";
    public static final String APPLICATION_CREATED = "APPLICATION_CREATED";
    public static final String APPLICATION_STATUS_CHANGED = "APPLICATION_STATUS_CHANGED";
    public static final String INVITATION_CREATED = "INVITATION_CREATED";
    public static final String INVITATION_OPENED = "INVITATION_OPENED";
    public static final String INVITATION_ACCEPTED = "INVITATION_ACCEPTED";
    public static final String INVITATION_RESENT = "INVITATION_RESENT";
    public static final String INVITATION_REVOKED = "INVITATION_REVOKED";
    public static final String INVITATION_EXPIRED = "INVITATION_EXPIRED";
    public static final String INVITATION_REMINDED = "INVITATION_REMINDED";

    // Assessment session engine (phase P7). Payloads/answers are NEVER
    // logged — metadata carries public ids, step orders and timestamps only.
    public static final String SESSION_CREATED = "SESSION_CREATED";
    public static final String SESSION_STARTED = "SESSION_STARTED";
    public static final String SESSION_RESUMED = "SESSION_RESUMED";
    public static final String SESSION_STEP_STARTED = "SESSION_STEP_STARTED";
    public static final String SESSION_ANSWER_SAVED = "SESSION_ANSWER_SAVED";
    public static final String SESSION_STEP_SUBMITTED = "SESSION_STEP_SUBMITTED";
    public static final String SESSION_COMPLETED = "SESSION_COMPLETED";
    public static final String SESSION_EXPIRED = "SESSION_EXPIRED";

    // Secure code execution (phase P8). Source code is NEVER logged —
    // metadata carries run/session public ids, language and status only.
    public static final String CODE_RUN_REQUESTED = "CODE_RUN_REQUESTED";
    public static final String CODE_RUN_COMPLETED = "CODE_RUN_COMPLETED";
    public static final String CODE_RUN_FAILED = "CODE_RUN_FAILED";

    // Scoring & evaluation engine (phase P9). Candidate answers, source
    // code and answer keys are NEVER logged — metadata carries public ids,
    // statuses, verdicts and aggregate totals only.
    public static final String SCORE_CALCULATION_STARTED = "SCORE_CALCULATION_STARTED";
    public static final String SCORE_CALCULATED = "SCORE_CALCULATED";
    public static final String SCORE_RECALCULATED = "SCORE_RECALCULATED";
    public static final String MANUAL_RUBRIC_SCORED = "MANUAL_RUBRIC_SCORED";
    public static final String MANUAL_SCORE_OVERRIDE = "MANUAL_SCORE_OVERRIDE";
    public static final String SCORING_CONFIG_UPDATED = "SCORING_CONFIG_UPDATED";

    // Application workspace (phase P10). Note bodies and decision reasons
    // are recruiter-internal — metadata carries public ids and the decision
    // value only, never free text.
    public static final String APPLICATION_NOTE_CREATED = "APPLICATION_NOTE_CREATED";
    public static final String APPLICATION_NOTE_UPDATED = "APPLICATION_NOTE_UPDATED";
    public static final String APPLICATION_NOTE_DELETED = "APPLICATION_NOTE_DELETED";
    public static final String APPLICATION_DECISION_MADE = "APPLICATION_DECISION_MADE";

    // AI assistance layer (phase P12). Prompts, candidate data and the API
    // key are NEVER logged — metadata carries the feature, model, latency
    // and outcome only.
    public static final String AI_SUMMARY_GENERATED = "AI_SUMMARY_GENERATED";
    public static final String AI_QROC_ASSIST_GENERATED = "AI_QROC_ASSIST_GENERATED";
    public static final String AI_VARIANT_GENERATED = "AI_VARIANT_GENERATED";
    public static final String AI_ASSIST_FAILED = "AI_ASSIST_FAILED";

    // Organization settings & reporting. Report exports never
    // log row content — metadata carries the filter and the row count only.
    public static final String ORGANIZATION_UPDATED = "ORGANIZATION_UPDATED";
    public static final String REPORT_EXPORTED = "REPORT_EXPORTED";

    // Live interview (phase P14). Video/audio content is NEVER logged —
    // metadata carries public ids, participant types and status only.
    public static final String LIVE_INTERVIEW_CREATED = "LIVE_INTERVIEW_CREATED";
    public static final String LIVE_INTERVIEW_OPENED = "LIVE_INTERVIEW_OPENED";
    public static final String LIVE_INTERVIEW_STARTED = "LIVE_INTERVIEW_STARTED";
    public static final String LIVE_INTERVIEW_PAUSED = "LIVE_INTERVIEW_PAUSED";
    public static final String LIVE_INTERVIEW_RESUMED = "LIVE_INTERVIEW_RESUMED";
    public static final String LIVE_INTERVIEW_COMPLETED = "LIVE_INTERVIEW_COMPLETED";
    public static final String LIVE_INTERVIEW_CANCELLED = "LIVE_INTERVIEW_CANCELLED";
    public static final String LIVE_INTERVIEW_EXPIRED = "LIVE_INTERVIEW_EXPIRED";
    public static final String LIVE_PARTICIPANT_JOINED = "LIVE_PARTICIPANT_JOINED";
    public static final String LIVE_PARTICIPANT_LEFT = "LIVE_PARTICIPANT_LEFT";
    public static final String LIVE_STEP_CHANGED = "LIVE_STEP_CHANGED";
    public static final String LIVE_NOTE_CREATED = "LIVE_NOTE_CREATED";
    public static final String LIVE_NOTE_UPDATED = "LIVE_NOTE_UPDATED";

    private AuditActions() {
    }
}
