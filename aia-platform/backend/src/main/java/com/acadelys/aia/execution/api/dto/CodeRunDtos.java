package com.acadelys.aia.execution.api.dto;

import com.acadelys.aia.execution.api.ExecutionMessages.CompileResult;
import com.acadelys.aia.execution.api.ExecutionMessages.TestSummary;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Candidate-facing code-run DTOs. SAFETY CONTRACT: nothing here may ever
 * carry the test bundle reference, hidden-test names/bodies/expectations,
 * object-storage keys or internal database ids. Hidden tests surface only
 * as aggregate counters inside {@link TestSummary}.
 */
public final class CodeRunDtos {

    private CodeRunDtos() {
    }

    /**
     * Run request: the source the candidate wants to execute. The backend
     * persists it through the same idempotent answer upsert as autosave
     * before enqueueing, so the run and the saved answer can never diverge.
     */
    public record RunRequest(
            @NotBlank String questionId,
            @NotBlank String language,
            @NotNull String sourceCode) {
    }

    /** Candidate-safe view of one run (creation response and polling). */
    public record RunView(
            String runId,
            String status,
            boolean terminal,
            String exitClass,
            CompileResult compile,
            TestSummary tests,
            Integer durationMs,
            String message,
            LocalDateTime queuedAt,
            LocalDateTime startedAt,
            LocalDateTime completedAt) {
    }

    /** Recent run history of one question (newest first). */
    public record RunListResponse(List<RunView> runs, int remainingRuns) {

        public RunListResponse {
            runs = List.copyOf(runs);
        }
    }
}
