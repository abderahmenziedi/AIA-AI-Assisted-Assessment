package com.acadelys.aia.infrastructure.storage;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Actuator health contribution for object storage. Disabled in the test
 * profile (no MinIO available) via {@code aia.storage.health-enabled=false}.
 */
@Component("objectStorage")
@ConditionalOnProperty(value = "aia.storage.health-enabled", havingValue = "true", matchIfMissing = true)
public class ObjectStorageHealthIndicator implements HealthIndicator {

    private final ObjectStoragePort objectStorage;

    public ObjectStorageHealthIndicator(ObjectStoragePort objectStorage) {
        this.objectStorage = objectStorage;
    }

    @Override
    public Health health() {
        return objectStorage.isAvailable()
                ? Health.up().build()
                : Health.down().withDetail("reason", "object storage unreachable").build();
    }
}
