package com.smartdesk.ai.config;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 异步文档解析队列配置（含死信队列 DLQ）
 */
@Configuration
public class RabbitMqConfig {

    public static final String DOC_EXCHANGE = "smartdesk.doc.exchange";
    public static final String DOC_INGEST_QUEUE = "smartdesk.doc.ingest.queue";
    public static final String DOC_INGEST_ROUTING_KEY = "doc.ingest";

    public static final String DOC_DLX_EXCHANGE = "smartdesk.doc.dlx.exchange";
    public static final String DOC_DLQ_QUEUE = "smartdesk.doc.dlq.queue";
    public static final String DOC_DLQ_ROUTING_KEY = "doc.dlq";

    @Bean
    public DirectExchange docExchange() {
        return new DirectExchange(DOC_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange docDlxExchange() {
        return new DirectExchange(DOC_DLX_EXCHANGE, true, false);
    }

    @Bean
    public Queue docIngestQueue() {
        return QueueBuilder.durable(DOC_INGEST_QUEUE)
                .withArgument("x-dead-letter-exchange", DOC_DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DOC_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue docDlqQueue() {
        return QueueBuilder.durable(DOC_DLQ_QUEUE).build();
    }

    @Bean
    public Binding docIngestBinding(Queue docIngestQueue, DirectExchange docExchange) {
        return BindingBuilder.bind(docIngestQueue).to(docExchange).with(DOC_INGEST_ROUTING_KEY);
    }

    @Bean
    public Binding docDlqBinding(Queue docDlqQueue, DirectExchange docDlxExchange) {
        return BindingBuilder.bind(docDlqQueue).to(docDlxExchange).with(DOC_DLQ_ROUTING_KEY);
    }
}
