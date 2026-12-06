package com.acadelys.aia.execution.application;

import com.acadelys.aia.common.web.CorrelationIdFilter;
import com.acadelys.aia.execution.api.ExecutionMessages.ExecutionResultV1;
import com.acadelys.aia.execution.infrastructure.ExecutionQueuesConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Consumes normalized runner results from {@code aia.execution.result}
 * (architecture doc §14.3/§16.4). Idempotent by run id — duplicates and late
 * messages update nothing and are acked. A message that throws is redelivered
 * and eventually dead-lettered by the broker policy; the stuck-run sweeper
 * still guarantees the candidate is never stranded.
 */
@Component
public class ExecutionResultConsumer {

    private static final Logger log = LoggerFactory.getLogger(ExecutionResultConsumer.class);

    private final CodeRunService codeRunService;

    public ExecutionResultConsumer(CodeRunService codeRunService) {
        this.codeRunService = codeRunService;
    }

    @RabbitListener(queues = ExecutionQueuesConfig.RESULT_QUEUE)
    public void onResult(ExecutionResultV1 result) {
        String correlationId = result == null ? null : result.correlationId();
        if (correlationId != null) {
            MDC.put(CorrelationIdFilter.MDC_KEY, correlationId);
        }
        try {
            codeRunService.ingestResult(result);
        } finally {
            if (correlationId != null) {
                MDC.remove(CorrelationIdFilter.MDC_KEY);
            }
        }
        if (result != null) {
            log.debug("Processed execution result for run {}.", result.runId());
        }
    }
}
