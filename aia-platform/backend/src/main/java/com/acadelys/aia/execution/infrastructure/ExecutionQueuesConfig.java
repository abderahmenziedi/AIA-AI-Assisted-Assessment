package com.acadelys.aia.execution.infrastructure;

import com.acadelys.aia.infrastructure.messaging.MessagingConventions;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Execution queue topology (architecture doc §16.2/§16.3, ADR-4):
 * {@code aia.execution.request} (backend → runner) and
 * {@code aia.execution.result} (runner → backend), each with a dead-letter
 * queue on the shared DLX. Declared idempotently at startup; the runner
 * declares the same names with the same settings, so either side may start
 * first.
 */
@Configuration
@EnableScheduling
public class ExecutionQueuesConfig {

    public static final String REQUEST_QUEUE = MessagingConventions.QUEUE_PREFIX
            + "execution.request";
    public static final String RESULT_QUEUE = MessagingConventions.QUEUE_PREFIX
            + "execution.result";

    @Bean
    public DirectExchange executionDirectExchange() {
        return new DirectExchange(MessagingConventions.EXCHANGE_DIRECT, true, false);
    }

    @Bean
    public DirectExchange executionDlxExchange() {
        return new DirectExchange(MessagingConventions.EXCHANGE_DLX, true, false);
    }

    @Bean
    public Queue executionRequestQueue() {
        return QueueBuilder.durable(REQUEST_QUEUE)
                .deadLetterExchange(MessagingConventions.EXCHANGE_DLX)
                .deadLetterRoutingKey(REQUEST_QUEUE + MessagingConventions.DLQ_SUFFIX)
                .build();
    }

    @Bean
    public Queue executionRequestDlq() {
        return QueueBuilder.durable(REQUEST_QUEUE + MessagingConventions.DLQ_SUFFIX).build();
    }

    @Bean
    public Queue executionResultQueue() {
        return QueueBuilder.durable(RESULT_QUEUE)
                .deadLetterExchange(MessagingConventions.EXCHANGE_DLX)
                .deadLetterRoutingKey(RESULT_QUEUE + MessagingConventions.DLQ_SUFFIX)
                .build();
    }

    @Bean
    public Queue executionResultDlq() {
        return QueueBuilder.durable(RESULT_QUEUE + MessagingConventions.DLQ_SUFFIX).build();
    }

    @Bean
    public Binding executionRequestBinding() {
        return BindingBuilder.bind(executionRequestQueue())
                .to(executionDirectExchange()).with(REQUEST_QUEUE);
    }

    @Bean
    public Binding executionRequestDlqBinding() {
        return BindingBuilder.bind(executionRequestDlq())
                .to(executionDlxExchange()).with(REQUEST_QUEUE + MessagingConventions.DLQ_SUFFIX);
    }

    @Bean
    public Binding executionResultBinding() {
        return BindingBuilder.bind(executionResultQueue())
                .to(executionDirectExchange()).with(RESULT_QUEUE);
    }

    @Bean
    public Binding executionResultDlqBinding() {
        return BindingBuilder.bind(executionResultDlq())
                .to(executionDlxExchange()).with(RESULT_QUEUE + MessagingConventions.DLQ_SUFFIX);
    }
}
