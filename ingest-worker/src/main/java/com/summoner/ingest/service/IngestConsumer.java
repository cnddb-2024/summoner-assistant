package com.summoner.ingest.service;

import com.summoner.ingest.model.IngestDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 入库消费者：幂等 → 分块 → 嵌入 → 向量入库 → 完成标记。
 *
 * <p>幂等双层设计：</p>
 * <ol>
 *   <li><b>向量层幂等</b>：chunk ID 确定性生成（docId:chunk:i）——RedisVectorStore
 *       按 ID 覆盖写，重复消费同 docId 不会产生重复向量；重试重入也安全。</li>
 *   <li><b>done 标记</b>：Redis SETNX sa:ingest:done:&lt;docId&gt;（TTL 7d）——
 *       已完成文档直接 ack 跳过，省重复嵌入成本（不拦截首次，仅拦截已成功者）。</li>
 * </ol>
 *
 * <p>失败路径：嵌入/入库抛异常 → 监听器本地重试（2s 起 ×2 间隔，共 3 次）→
 * 仍失败 reject → DLX → sa.ingest.dlq（消息不丢，人工排查重放）。</p>
 */
@Service
public class IngestConsumer {

    private static final Logger log = LoggerFactory.getLogger(IngestConsumer.class);
    private static final String DONE_KEY = "sa:ingest:done:";
    private static final Duration DONE_TTL = Duration.ofDays(7);

    private final VectorStore vectorStore;
    private final DocumentChunker chunker;
    private final StringRedisTemplate redis;

    public IngestConsumer(VectorStore vectorStore, DocumentChunker chunker, StringRedisTemplate redis) {
        this.vectorStore = vectorStore;
        this.chunker = chunker;
        this.redis = redis;
    }

    @RabbitListener(queues = "sa.ingest.queue")
    public void onDocument(IngestDocument doc) {
        if (doc == null || doc.docId() == null || doc.content() == null || doc.content().isBlank()) {
            log.warn("丢弃非法消息：{}", doc);
            return;
        }
        String doneKey = DONE_KEY + doc.docId();
        Boolean alreadyDone = redis.opsForValue().setIfAbsent(doneKey, "1", DONE_TTL);
        if (Boolean.FALSE.equals(alreadyDone)) {
            log.info("幂等跳过：doc {} 已入库", doc.docId());
            return;
        }
        try {
            List<String> chunks = chunker.chunk(doc.content());
            if (chunks.isEmpty()) {
                log.warn("文档 {} 内容为空，仅做完成标记", doc.docId());
                return;
            }
            List<Document> documents = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                Map<String, Object> metadata = new HashMap<>();
                metadata.put("docId", doc.docId());
                metadata.put("source", doc.source());
                metadata.put("title", doc.title());
                metadata.put("chunkIndex", i);
                metadata.put("chunkTotal", chunks.size());
                // 确定性 chunk ID：同 docId 重发/重试在向量层天然覆盖
                documents.add(Document.builder()
                        .id(doc.docId() + ":chunk:" + i)
                        .text(chunks.get(i))
                        .metadata(metadata)
                        .build());
            }
            vectorStore.add(documents);
            log.info("入库完成：doc {} → {} chunks（source={}）", doc.docId(), chunks.size(), doc.source());
        } catch (Exception e) {
            // 释放 done 标记：重试/重投递时允许重新处理
            redis.delete(doneKey);
            log.error("入库失败：doc {}，等待重试（耗尽后进 DLQ）", doc.docId(), e);
            throw e instanceof RuntimeException re ? re : new IllegalStateException(e);
        }
    }
}
