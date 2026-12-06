package com.acadelys.aia.execution.api;

import java.util.List;

/**
 * The versioned JSON contract between the backend and the isolated runner
 * (architecture doc §14.2/§16.3). Mirrored by {@code runner/src/contract.ts}
 * — any change here is a contract change and must bump {@code version}.
 *
 * <p>PRIVACY INVARIANTS: request messages carry ONLY the run's public ULID,
 * the language, object-storage references and resolved limits — no PII, no
 * candidate identity, no internal database ids, no organization data. Result
 * messages carry the normalized outcome with per-case detail for VISIBLE
 * tests only; hidden tests are reported strictly as aggregate counts.</p>
 */
public final class ExecutionMessages {

    /** Contract version stamped on every message. */
    public static final int VERSION = 1;

    private ExecutionMessages() {
    }

    /** Backend → runner: one execution job. */
    public record ExecutionRequestV1(
            int version,
            String runId,
            String language,
            String sourceBucket,
            String sourceKey,
            String testBundleBucket,
            String testBundleKey,
            Integer timeLimitSec,
            Integer memoryLimitMb,
            String correlationId) {
    }

    /**
     * Runner → backend: a progress marker ({@code status = RUNNING}) or the
     * terminal outcome of one job. Idempotent by {@code runId}.
     */
    public record ExecutionResultV1(
            int version,
            String runId,
            String status,
            String exitClass,
            CompileResult compile,
            TestSummary tests,
            Integer durationMs,
            Integer memoryKb,
            String message,
            String logKey,
            String correlationId) {
    }

    /** Compile/setup phase outcome (null for interpreted languages). */
    public record CompileResult(boolean ok, String output) {
    }

    /**
     * Aggregate test outcome. {@code cases} lists visible tests only;
     * hidden tests exist solely as the {@code hiddenTotal}/{@code hiddenPassed}
     * counters — their names, bodies and expectations never leave the runner.
     */
    public record TestSummary(
            int total,
            int passed,
            int failed,
            int hiddenTotal,
            int hiddenPassed,
            List<TestCaseResult> cases) {

        public TestSummary {
            cases = cases == null ? List.of() : List.copyOf(cases);
        }
    }

    /** One visible test case result. */
    public record TestCaseResult(String name, boolean passed, String message,
            Integer durationMs) {
    }
}
