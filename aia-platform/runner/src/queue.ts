/**
 * RabbitMQ integration: consumes `aia.execution.request`, publishes a
 * RUNNING marker and exactly one terminal ExecutionResultV1 per job on
 * `aia.execution.result`. Declares the same topology as the backend
 * (idempotent) so either side may start first.
 *
 * Failure policy: a job that cannot be processed still ACKs after a
 * SYSTEM_ERROR result — the backend's conditional update plus the stuck-run
 * sweeper make this safe, and a poisoned message can never loop forever.
 */

import amqplib from 'amqplib';
import type { Channel, ChannelModel, ConsumeMessage } from 'amqplib';
import type { RunnerConfig } from './config.js';
import { CONTRACT_VERSION, type ExecutionRequestV1, type ExecutionResultV1 } from './contract.js';
import { log } from './logger.js';

export type JobHandler = (request: ExecutionRequestV1) => Promise<ExecutionResultV1>;

export class QueueWorker {
  private connection: ChannelModel | null = null;
  private channel: Channel | null = null;

  constructor(private readonly config: RunnerConfig, private readonly handler: JobHandler) {}

  get connected(): boolean {
    return this.channel !== null;
  }

  async start(): Promise<void> {
    const { config } = this;
    this.connection = await amqplib.connect(config.rabbitUrl);
    this.connection.on('close', () => {
      log.warn('RabbitMQ connection closed; reconnecting in 5s.');
      this.channel = null;
      this.connection = null;
      setTimeout(() => void this.start().catch((error: Error) =>
        log.error('Reconnect failed.', { error: error.message })), 5000);
    });

    const channel = await this.connection.createChannel();
    this.channel = channel;
    await channel.prefetch(config.prefetch);

    await channel.assertExchange(config.exchange, 'direct', { durable: true });
    await channel.assertExchange(config.dlxExchange, 'direct', { durable: true });
    for (const queue of [config.requestQueue, config.resultQueue]) {
      await channel.assertQueue(`${queue}.dlq`, { durable: true });
      await channel.bindQueue(`${queue}.dlq`, config.dlxExchange, `${queue}.dlq`);
      await channel.assertQueue(queue, {
        durable: true,
        deadLetterExchange: config.dlxExchange,
        deadLetterRoutingKey: `${queue}.dlq`,
      });
      await channel.bindQueue(queue, config.exchange, queue);
    }

    await channel.consume(config.requestQueue, (message) => void this.onMessage(message));
    log.info('Consuming execution requests.', { queue: config.requestQueue });
  }

  private async onMessage(message: ConsumeMessage | null): Promise<void> {
    if (!message || !this.channel) {
      return;
    }
    let request: ExecutionRequestV1 | null = null;
    try {
      request = JSON.parse(message.content.toString('utf-8')) as ExecutionRequestV1;
    } catch {
      log.error('Unparseable execution request discarded.');
      this.channel.nack(message, false, false); // → DLQ
      return;
    }

    if (!request.runId || request.version !== CONTRACT_VERSION) {
      log.error('Invalid execution request discarded.', {
        runId: request.runId ?? null, version: request.version ?? null,
      });
      this.channel.nack(message, false, false);
      return;
    }

    log.info('Job received.', { runId: request.runId, language: request.language });
    this.publishResult({
      version: CONTRACT_VERSION, runId: request.runId, status: 'RUNNING',
      exitClass: null, compile: null, tests: null, durationMs: null, memoryKb: null,
      message: null, logKey: null, correlationId: request.correlationId ?? null,
    });

    let result: ExecutionResultV1;
    try {
      result = await this.handler(request);
    } catch (error) {
      log.error('Job handler failed.', { runId: request.runId, error: (error as Error).message });
      result = {
        version: CONTRACT_VERSION, runId: request.runId, status: 'SYSTEM_ERROR',
        exitClass: 'SANDBOX_ERROR', compile: null, tests: null, durationMs: null,
        memoryKb: null, message: 'The execution failed for a technical reason. Please run again.',
        logKey: null, correlationId: request.correlationId ?? null,
      };
    }
    this.publishResult(result);
    this.channel.ack(message);
    log.info('Job finished.', { runId: request.runId, status: result.status });
  }

  private publishResult(result: ExecutionResultV1): void {
    if (!this.channel) {
      log.error('Cannot publish result: channel closed.', { runId: result.runId });
      return;
    }
    this.channel.publish(this.config.exchange, this.config.resultQueue,
      Buffer.from(JSON.stringify(result), 'utf-8'),
      { persistent: true, contentType: 'application/json' });
  }
}
