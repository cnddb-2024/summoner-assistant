package com.summoner.ingest.controller;

import com.summoner.ingest.config.RabbitMqConfig;
import com.summoner.ingest.model.IngestDocument;
import com.summoner.ingest.service.CorpusSeeder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 入库请求入口：POST /api/ingest/docs 发布消息（生产者只发消息不干活——
 * 解耦演示的核心：请求立即返回，嵌入入库在 worker 异步完成）。
 *
 * <p>语料播种：POST /api/ingest/seed 从 Data Dragon 拉英雄/装备总表拆文档
 * 逐条入队（约 400+ 条），快速构建演示知识库。</p>
 */
@RestController
public class IngestController {

    private final RabbitTemplate rabbit;
    private final CorpusSeeder seeder;
    private final AtomicLong published = new AtomicLong();

    public IngestController(RabbitTemplate rabbit, CorpusSeeder seeder) {
        this.rabbit = rabbit;
        this.seeder = seeder;
    }

    @PostMapping("/api/ingest/docs")
    public Map<String, Object> submit(@RequestBody IngestDocument doc) {
        if (doc.docId() == null || doc.docId().isBlank()) {
            doc = new IngestDocument(UUID.randomUUID().toString(), doc.source(), doc.title(), doc.content());
        }
        rabbit.convertAndSend(RabbitMqConfig.EXCHANGE, RabbitMqConfig.ROUTING_KEY, doc);
        long total = published.incrementAndGet();
        return Map.of("status", "accepted", "docId", doc.docId(), "publishedTotal", total);
    }

    @PostMapping("/api/ingest/seed")
    public Map<String, Object> seed() {
        int count = seeder.publishCorpus();
        return Map.of("status", "accepted", "docsPublished", count);
    }

    @GetMapping("/api/ingest/status")
    public Map<String, Object> status() {
        return Map.of("service", "ingest-worker", "publishedTotal", published.get(),
                "queue", RabbitMqConfig.QUEUE, "dlq", RabbitMqConfig.DLQ);
    }
}
