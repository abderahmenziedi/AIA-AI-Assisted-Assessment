package com.acadelys.aia.infrastructure.messaging;

/**
 * RabbitMQ naming conventions (architecture doc §16.2, ADR-4).
 *
 * <p>Queues are declared by the phase that owns them, always following:
 * queue {@code aia.<domain>.<action>} bound to {@link #EXCHANGE_DIRECT} with
 * the queue name as routing key, plus a matching {@code <queue>.dlq} bound
 * to {@link #EXCHANGE_DLX}. Messages are versioned JSON carrying public IDs
 * and a correlation ID — never PII, never internal database IDs. Producers
 * publish through the transactional outbox (§16.5); consumers are
 * idempotent with manual acks and bounded retries.</p>
 */
public final class MessagingConventions {

    public static final String EXCHANGE_DIRECT = "aia.direct";
    public static final String EXCHANGE_DLX = "aia.dlx";
    public static final String QUEUE_PREFIX = "aia.";
    public static final String DLQ_SUFFIX = ".dlq";

    private MessagingConventions() {
    }
}
