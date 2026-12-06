# RabbitMQ — conventions

RabbitMQ transports asynchronous work (architecture doc §16, ADR-4): code
execution, scoring computation, report/PDF generation, exports, integrity
analysis, notifications, replay compaction.

## Topology conventions (binding for future phases)

| Concept | Convention | Example |
|---|---|---|
| Business exchange | single direct exchange `aia.direct` | `aia.direct` |
| Dead-letter exchange | `aia.dlx` | `aia.dlx` |
| Queue names | `aia.<domain>.<action>` | `aia.execution.request`, `aia.report.generate` |
| Dead-letter queues | `<queue>.dlq` | `aia.execution.request.dlq` |
| Routing keys | equal to the queue name | `aia.execution.request` |
| Message format | versioned JSON, `messageVersion` field, ULID public IDs only, `correlationId` mandatory, no PII | — |
| Delivery | manual acks, idempotent consumers, bounded retries, then DLQ | — |

Queues and bindings are declared **in application code** (Spring AMQP
declarables) by the phase that owns them — the broker itself carries no
pre-provisioned business topology. Producers publish through the
transactional outbox (architecture doc §16.5), never directly from request
threads.

## Local access

- AMQP: `localhost:5672`
- Management UI: <http://localhost:15672> (credentials from `.env`)
