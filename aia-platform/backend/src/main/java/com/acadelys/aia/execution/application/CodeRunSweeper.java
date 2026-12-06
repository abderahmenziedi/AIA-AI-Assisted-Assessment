package com.acadelys.aia.execution.application;

import com.acadelys.aia.execution.infrastructure.CodeRunRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Safety net for lost jobs (P8 §53): any run still QUEUED/RUNNING past the
 * configured TTL becomes SYSTEM_ERROR, so a crashed runner, a dead-lettered
 * message or a broker outage never strands a candidate on an infinite
 * spinner. The candidate simply runs again — a SYSTEM_ERROR outcome never
 * counts against scoring.
 */
@Component
public class CodeRunSweeper {

    private static final Logger log = LoggerFactory.getLogger(CodeRunSweeper.class);

    private static final String SWEEP_MESSAGE =
            "The execution did not complete in time. Please run again.";

    private final CodeRunRepository runRepository;
    private final ExecutionProperties properties;
    private final Clock clock;

    public CodeRunSweeper(CodeRunRepository runRepository, ExecutionProperties properties,
            Clock clock) {
        this.runRepository = runRepository;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "PT60S", initialDelayString = "PT60S")
    @Transactional
    public void sweepStuckRuns() {
        LocalDateTime now = LocalDateTime.now(clock);
        int swept = runRepository.expireStuck(now.minusSeconds(properties.stuckRunTtlSec()),
                SWEEP_MESSAGE, now);
        if (swept > 0) {
            log.warn("Swept {} stuck code run(s) to SYSTEM_ERROR.", swept);
        }
    }
}
