package com.acadelys.aia.infrastructure.storage;

import java.util.Optional;

/**
 * Abstraction over S3-compatible object storage (architecture doc §17,
 * ADR-6). Application code depends on this port only — never on AWS SDK or
 * MinIO-specific types (enforced by ArchUnit).
 *
 * <p>The code-execution phase (P8) uses this port to stage candidate source
 * into the {@code aia-code} bucket before enqueuing a run, and to read back
 * sanitized execution logs. Byte streaming goes through the API here rather
 * than pre-signed URLs because the runner authenticates to storage directly
 * with its own scoped credentials — the browser never touches object
 * storage.</p>
 */
public interface ObjectStoragePort {

    /** True when the storage backend is reachable and responsive. */
    boolean isAvailable();

    /**
     * Store an object, overwriting any existing object at the key. The key is
     * caller-controlled and must already be a safe, opaque path (no candidate
     * input concatenated without sanitization).
     */
    void putObject(String bucket, String key, byte[] content, String contentType);

    /** Read an object's bytes, or empty when the key does not exist. */
    Optional<byte[]> getObject(String bucket, String key);

    /** Whether an object exists at the key. */
    boolean objectExists(String bucket, String key);
}
