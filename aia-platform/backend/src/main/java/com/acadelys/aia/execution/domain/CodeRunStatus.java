package com.acadelys.aia.execution.domain;

import java.util.Set;

/**
 * Lifecycle of a single code execution (architecture doc §14; prompt P8 §19).
 *
 * <p>{@code QUEUED} and {@code RUNNING} are the only non-terminal states. Every
 * other value is a deterministic terminal outcome. A limit breach maps to its
 * specific terminal status ({@code TIME_LIMIT_EXCEEDED} / {@code MEMORY_LIMIT_EXCEEDED}
 * / {@code OUTPUT_LIMIT_EXCEEDED}) — never to {@code SYSTEM_ERROR}, which is
 * reserved for genuine infrastructure faults and always earns the candidate a
 * free retry.</p>
 */
public enum CodeRunStatus {

    QUEUED,
    RUNNING,
    COMPLETED,
    COMPILE_ERROR,
    TEST_FAILURE,
    TIME_LIMIT_EXCEEDED,
    MEMORY_LIMIT_EXCEEDED,
    OUTPUT_LIMIT_EXCEEDED,
    RUNTIME_ERROR,
    SYSTEM_ERROR,
    CANCELLED;

    private static final Set<CodeRunStatus> NON_TERMINAL = Set.of(QUEUED, RUNNING);

    public boolean isTerminal() {
        return !NON_TERMINAL.contains(this);
    }

    public boolean isInFlight() {
        return NON_TERMINAL.contains(this);
    }
}
