package com.acadelys.aia.common.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Injected UTC clock (architecture doc §22: no direct {@code now()} calls in
 * domain logic so time-dependent behavior stays testable and deterministic).
 * All persisted timestamps are UTC by convention.
 */
@Configuration
public class TimeConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
