package com.acadelys.aia.infrastructure.storage;

/**
 * Thrown when an object-storage operation fails for an infrastructure reason
 * (network, credentials, backend error). Callers treat this as a transient
 * system fault — never as candidate-visible content.
 */
public class ObjectStorageException extends RuntimeException {

    public ObjectStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
