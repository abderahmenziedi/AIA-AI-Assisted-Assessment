package com.acadelys.aia.question.domain;

/**
 * Controlled languages for CODE/DEBUG tasks. The set matches what the
 * future runner phase plans to support; adding a language is a code change
 * by design (each one needs a sandbox image).
 */
public enum CodeLanguage {
    JAVA,
    PYTHON,
    JAVASCRIPT,
    TYPESCRIPT,
    GO,
    CSHARP,
    SQL
}
