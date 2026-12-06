package com.acadelys.aia;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Acadelys Interview Automator API — modular monolith entry point.
 *
 * <p>Module boundaries and layering rules are defined in
 * {@code docs/architecture/01-product-system-architecture.md} (§10) and are
 * enforced by ArchUnit tests. Each top-level package under
 * {@code com.acadelys.aia} is a bounded module; cross-module access goes
 * through application-layer APIs or domain events only.</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class AiaApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiaApplication.class, args);
    }
}
