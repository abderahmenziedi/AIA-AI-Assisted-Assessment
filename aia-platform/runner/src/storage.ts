/**
 * Object storage access (MinIO / S3). The runner reads the staged candidate
 * source and the trusted test bundle, and writes the sanitized execution
 * log. It authenticates with its own credentials — pre-signed URLs and
 * browser access do not exist in this path.
 */

import {
  GetObjectCommand,
  PutObjectCommand,
  S3Client,
} from '@aws-sdk/client-s3';
import type { RunnerConfig } from './config.js';

export class Storage {
  private readonly client: S3Client;
  private readonly bucket: string;

  constructor(config: RunnerConfig) {
    this.client = new S3Client({
      endpoint: config.s3Endpoint,
      region: config.s3Region,
      forcePathStyle: true,
      credentials: {
        accessKeyId: config.s3AccessKey,
        secretAccessKey: config.s3SecretKey,
      },
    });
    this.bucket = config.codeBucket;
  }

  async getText(bucket: string | null, key: string): Promise<string> {
    const response = await this.client.send(
      new GetObjectCommand({ Bucket: bucket ?? this.bucket, Key: key }),
    );
    if (!response.Body) {
      throw new Error(`Empty object body for ${key}`);
    }
    return response.Body.transformToString('utf-8');
  }

  async putText(key: string, content: string): Promise<void> {
    await this.client.send(
      new PutObjectCommand({
        Bucket: this.bucket,
        Key: key,
        Body: content,
        ContentType: 'text/plain; charset=utf-8',
      }),
    );
  }
}
