package com.acadelys.aia.common.error;

/**
 * Stable, machine-readable error codes shared with the frontend error
 * mapping (architecture doc §20.4).
 *
 * <p>Business modules will add their own namespaced codes
 * (e.g. {@code AIA-SESSION-002}) alongside these cross-cutting ones.</p>
 */
public final class ErrorCodes {

    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String MALFORMED_REQUEST = "MALFORMED_REQUEST";
    public static final String RESOURCE_NOT_FOUND = "RESOURCE_NOT_FOUND";
    public static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    public static final String UNSUPPORTED_MEDIA_TYPE = "UNSUPPORTED_MEDIA_TYPE";
    public static final String ACCESS_DENIED = "ACCESS_DENIED";
    public static final String CONFLICT = "CONFLICT";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";

    // Identity & authentication (phase P1)
    public static final String UNAUTHENTICATED = "UNAUTHENTICATED";
    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String ACCOUNT_INACTIVE = "ACCOUNT_INACTIVE";
    public static final String REGISTRATION_REJECTED = "REGISTRATION_REJECTED";
    public static final String INVALID_REFRESH_TOKEN = "INVALID_REFRESH_TOKEN";
    public static final String RATE_LIMITED = "RATE_LIMITED";

    // Jobs & pipelines (phase P2)
    public static final String INVALID_STATUS_TRANSITION = "INVALID_STATUS_TRANSITION";
    public static final String JOB_ARCHIVED = "JOB_ARCHIVED";
    public static final String VERSION_IMMUTABLE = "VERSION_IMMUTABLE";
    public static final String PIPELINE_NOT_ACTIVATABLE = "PIPELINE_NOT_ACTIVATABLE";

    // Question bank & skills (phase P3)
    public static final String QUESTION_ARCHIVED = "QUESTION_ARCHIVED";
    public static final String QUESTION_NOT_PUBLISHABLE = "QUESTION_NOT_PUBLISHABLE";
    public static final String INVALID_QUESTION_BINDING = "INVALID_QUESTION_BINDING";

    // Candidates, applications & invitations (phase P6)
    public static final String APPLICATION_EXISTS = "APPLICATION_EXISTS";
    public static final String INVITATION_ALREADY_ACTIVE = "INVITATION_ALREADY_ACTIVE";
    public static final String INVITATION_NOT_ACTIVE = "INVITATION_NOT_ACTIVE";
    public static final String INVITATION_EXPIRED = "INVITATION_EXPIRED";
    public static final String INVITATION_REVOKED = "INVITATION_REVOKED";
    public static final String INVITATION_ALREADY_USED = "INVITATION_ALREADY_USED";

    // Assessment session engine (phase P7)
    public static final String SESSION_NOT_READY = "SESSION_NOT_READY";
    public static final String SESSION_NOT_STARTED = "SESSION_NOT_STARTED";
    public static final String SESSION_EXPIRED = "SESSION_EXPIRED";
    public static final String SESSION_COMPLETED = "SESSION_COMPLETED";
    public static final String STEP_LOCKED = "STEP_LOCKED";
    public static final String STEP_NOT_ACTIVE = "STEP_NOT_ACTIVE";
    public static final String STEP_EXPIRED = "STEP_EXPIRED";
    public static final String QUESTION_NOT_IN_STEP = "QUESTION_NOT_IN_STEP";
    public static final String INVALID_ANSWER_PAYLOAD = "INVALID_ANSWER_PAYLOAD";

    // Secure code execution (phase P8)
    public static final String RUN_IN_PROGRESS = "RUN_IN_PROGRESS";
    public static final String RUN_LIMIT_EXCEEDED = "RUN_LIMIT_EXCEEDED";
    public static final String RUN_COOLDOWN = "RUN_COOLDOWN";
    public static final String EXECUTION_UNAVAILABLE = "EXECUTION_UNAVAILABLE";

    // Scoring & evaluation engine (phase P9)
    public static final String SESSION_NOT_SCORABLE = "SESSION_NOT_SCORABLE";
    public static final String SCORE_ALREADY_EXISTS = "SCORE_ALREADY_EXISTS";
    public static final String SCORE_NOT_FOUND = "SCORE_NOT_FOUND";
    public static final String RUBRIC_INVALID = "RUBRIC_INVALID";
    public static final String SCORING_CONFIG_INVALID = "SCORING_CONFIG_INVALID";
    public static final String OVERRIDE_ALREADY_EXISTS = "OVERRIDE_ALREADY_EXISTS";
    public static final String QUESTION_NOT_REVIEWABLE = "QUESTION_NOT_REVIEWABLE";

    // Application workspace: notes & decisions (phase P10)
    public static final String NOTE_NOT_EDITABLE = "NOTE_NOT_EDITABLE";
    public static final String DECISION_REASON_REQUIRED = "DECISION_REASON_REQUIRED";
    public static final String DECISION_BLOCKED = "DECISION_BLOCKED";
    public static final String DECISION_CONFLICT = "DECISION_CONFLICT";

    // AI assistance layer (phase P12)
    public static final String AI_DISABLED = "AI_DISABLED";
    public static final String AI_UNAVAILABLE = "AI_UNAVAILABLE";
    public static final String AI_OUTPUT_INVALID = "AI_OUTPUT_INVALID";
    public static final String AI_NOT_APPLICABLE = "AI_NOT_APPLICABLE";
    public static final String FORBIDDEN = "FORBIDDEN";

    // SSO login (OAuth2 providers)
    public static final String SSO_IDENTITY_INVALID = "SSO_IDENTITY_INVALID";
    public static final String SSO_IDENTITY_CONFLICT = "SSO_IDENTITY_CONFLICT";

    private ErrorCodes() {
    }
}
