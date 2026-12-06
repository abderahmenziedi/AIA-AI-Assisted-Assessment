package com.acadelys.aia.infrastructure.storage;

import java.util.Optional;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * S3 implementation of {@link ObjectStoragePort}. The only class in the
 * application allowed to touch the AWS SDK (enforced by ArchUnit).
 */
@Component
public class S3ObjectStorageAdapter implements ObjectStoragePort {

    private final S3Client s3Client;

    public S3ObjectStorageAdapter(S3Client s3Client) {
        this.s3Client = s3Client;
    }

    @Override
    public boolean isAvailable() {
        try {
            s3Client.listBuckets();
            return true;
        } catch (SdkException exception) {
            return false;
        }
    }

    @Override
    public void putObject(String bucket, String key, byte[] content, String contentType) {
        try {
            s3Client.putObject(PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .contentType(contentType)
                    .build(), RequestBody.fromBytes(content));
        } catch (SdkException exception) {
            throw new ObjectStorageException("Failed to store object " + bucket + "/" + key,
                    exception);
        }
    }

    @Override
    public Optional<byte[]> getObject(String bucket, String key) {
        try {
            ResponseBytes<GetObjectResponse> response = s3Client.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(bucket).key(key).build());
            return Optional.of(response.asByteArray());
        } catch (NoSuchKeyException notFound) {
            return Optional.empty();
        } catch (SdkException exception) {
            throw new ObjectStorageException("Failed to read object " + bucket + "/" + key,
                    exception);
        }
    }

    @Override
    public boolean objectExists(String bucket, String key) {
        try {
            s3Client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (NoSuchKeyException notFound) {
            return false;
        } catch (SdkException exception) {
            throw new ObjectStorageException("Failed to stat object " + bucket + "/" + key,
                    exception);
        }
    }
}
