package com.acadelys.aia.question.domain;

/**
 * Controlled anti-cheat sensitivity of a question (cahier des charges §5.3).
 * Recorded now as authoring metadata; consumed by the future session/fraud
 * modules — no detection logic exists in this phase.
 */
public enum AntiCheatLevel {
    LOW,
    MEDIUM,
    HIGH
}
