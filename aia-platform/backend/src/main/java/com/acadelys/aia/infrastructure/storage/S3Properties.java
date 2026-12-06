package com.acadelys.aia.infrastructure.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * S3-compatible storage configuration (environment-driven; MinIO locally).
 */
@ConfigurationProperties(prefix = "aia.storage")
public record S3Properties(
        String endpoint,
        String accessKey,
        String secretKey,
        String region,
        boolean healthEnabled,
        Buckets buckets) {

    /** Bucket names per artifact family (architecture doc §17.1). */
    public record Buckets(String uploads, String code, String replays, String reports) {
    }
}
