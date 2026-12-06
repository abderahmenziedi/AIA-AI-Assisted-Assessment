package com.acadelys.aia.candidate.domain;

/**
 * How an application entered the system. P6 only supports recruiter-driven
 * creation; the enum exists so future channels (public apply links,
 * ATS imports) are additive data — not schema changes.
 */
public enum ApplicationSource {
    RECRUITER
}
