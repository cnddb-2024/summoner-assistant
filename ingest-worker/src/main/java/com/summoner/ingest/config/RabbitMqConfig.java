package com.summoner.ingest.config;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 拓扑声明：业务交换机 + 死信交换机。
 *
 * <pre>
 * sa.ingest.exchange (topic) --rk=ingest.doc--> sa.ingest.queue
 *     （队列带 DLX 参数；监听器本地重试 3 次耗尽后 reject）
 * sa.ingest.dlx (fanout) --> sa.ingest.dlq（人工排查/重放）
 * </pre>
 */
@Configuration
public class RabbitMqConfig {

    public static final String EXCHANGE = "sa.ingest.exchange";
    public static final String ROUTING_KEY = "ingest.doc";
    public static final String QUEUE = "sa.ingest.queue";
    public static final String DLX = "sa.ingest.dlx";
    public static final String DLQ = "sa.ingest.dlq";

    @Bean
    public TopicExchange ingestExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    @Bean
    public Queue ingestQueue() {
        return QueueBuilder.durable(QUEUE)
                .deadLetterExchange(DLX)     // 重试耗尽 reject 后进死信
                .build();
    }

    @Bean
    public Queue deadLetterQueue() {
        return QueueBuilder.durable(DLQ).build();
    }

    @Bean
    public TopicExchange deadLetterExchange() {
        return new TopicExchange(DLX, true, false);
    }
}
