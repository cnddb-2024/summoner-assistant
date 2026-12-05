package com.summoner.ingest;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 异步文档入库 worker：RabbitMQ 消费端（文档解析→分块→嵌入→向量入库）。
 *
 * <p>消息可靠性四保障对齐（前置教程体系）：
 * ① 生产确认（publisher confirm）② 持久化（durable exchange/queue + 持久化消息）
 * ③ 幂等消费（确定性 chunk ID + Redis done 标记）④ 失败重试 + DLQ。</p>
 */
@SpringBootApplication
public class IngestWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(IngestWorkerApplication.class, args);
    }
}
