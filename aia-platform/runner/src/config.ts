/**
 * Environment-driven configuration. Every value has a LOCAL DEV default;
 * deployments override through the environment (compose / orchestrator).
 */

export interface RunnerConfig {
  rabbitUrl: string;
  requestQueue: string;
  resultQueue: string;
  exchange: string;
  dlxExchange: string;
  prefetch: number;
  s3Endpoint: string;
  s3AccessKey: string;
  s3SecretKey: string;
  s3Region: string;
  codeBucket: string;
  dockerSocket: string;
  healthPort: number;
  /** Hard ceilings — requests beyond them are clamped, never honored. */
  maxTimeLimitSec: number;
  maxMemoryLimitMb: number;
  maxOutputBytes: number;
  maxCases: number;
}

function intEnv(name: string, fallback: number): number {
  const raw = process.env[name];
  const parsed = raw === undefined ? NaN : Number.parseInt(raw, 10);
  return Number.isFinite(parsed) ? parsed : fallback;
}

export function loadConfig(): RunnerConfig {
  const user = process.env.RABBITMQ_USERNAME ?? 'aia';
  const pass = process.env.RABBITMQ_PASSWORD ?? 'aia_local_only';
  const host = process.env.RABBITMQ_HOST ?? 'localhost';
  const port = intEnv('RABBITMQ_PORT', 5672);
  return {
    rabbitUrl:
      process.env.RABBITMQ_URL ??
      `amqp://${encodeURIComponent(user)}:${encodeURIComponent(pass)}@${host}:${port}`,
    requestQueue: 'aia.execution.request',
    resultQueue: 'aia.execution.result',
    exchange: 'aia.direct',
    dlxExchange: 'aia.dlx',
    prefetch: intEnv('RUNNER_CONCURRENCY', 1),
    s3Endpoint: process.env.S3_ENDPOINT ?? 'http://localhost:9000',
    s3AccessKey: process.env.S3_ACCESS_KEY ?? 'aia_minio',
    s3SecretKey: process.env.S3_SECRET_KEY ?? 'aia_local_only',
    s3Region: process.env.S3_REGION ?? 'us-east-1',
    codeBucket: process.env.CODE_BUCKET ?? 'aia-code',
    dockerSocket: process.env.DOCKER_SOCKET ?? '/var/run/docker.sock',
    healthPort: intEnv('RUNNER_HEALTH_PORT', 8090),
    maxTimeLimitSec: intEnv('RUNNER_MAX_TIME_LIMIT_SEC', 30),
    maxMemoryLimitMb: intEnv('RUNNER_MAX_MEMORY_LIMIT_MB', 512),
    maxOutputBytes: intEnv('RUNNER_MAX_OUTPUT_BYTES', 65536),
    maxCases: intEnv('RUNNER_MAX_CASES', 100),
  };
}
