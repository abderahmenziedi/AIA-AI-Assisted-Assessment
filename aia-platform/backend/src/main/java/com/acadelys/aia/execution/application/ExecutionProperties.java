package com.acadelys.aia.execution.application;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Server-side execution policy (P8 §37/§53). Every value is authoritative
 * backend configuration — the candidate and the browser can influence none
 * of them. Question-level limits from the pinned code task are clamped to
 * the {@code max*} ceilings here so a misconfigured question can never
 * grant unbounded resources.
 *
 * @param defaultTimeLimitSec  wall-clock limit when the code task sets none
 * @param maxTimeLimitSec      hard ceiling for any run
 * @param defaultMemoryLimitMb container memory when the code task sets none
 * @param maxMemoryLimitMb     hard memory ceiling for any run
 * @param cooldownSec          minimum seconds between two runs of the same
 *                             question by the same candidate
 * @param maxRunsPerQuestion   run budget per question per step (evidence and
 *                             abuse bound)
 * @param stuckRunTtlSec       age after which a non-terminal run is swept to
 *                             SYSTEM_ERROR (crashed runner / lost message)
 * @param supportedLanguages   languages the deployed runner actually executes;
 *                             runs for other languages are rejected upfront
 *                             instead of queueing a job doomed to fail
 */
@ConfigurationProperties(prefix = "aia.execution")
public record ExecutionProperties(
        int defaultTimeLimitSec,
        int maxTimeLimitSec,
        int defaultMemoryLimitMb,
        int maxMemoryLimitMb,
        int cooldownSec,
        int maxRunsPerQuestion,
        int stuckRunTtlSec,
        List<String> supportedLanguages) {

    public ExecutionProperties {
        supportedLanguages = supportedLanguages == null
                ? List.of() : List.copyOf(supportedLanguages);
    }
}
