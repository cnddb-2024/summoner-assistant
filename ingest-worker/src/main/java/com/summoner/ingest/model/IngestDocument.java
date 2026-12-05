package com.summoner.ingest.model;

/**
 * 入库消息体（生产者 → MQ → 消费者共享口径）。
 *
 * @param docId   文档唯一 ID（幂等键；同 docId 重发 = 重新入库同内容，向量层按 ID 覆盖）
 * @param source  来源域（如 ddragon-champion / ddragon-item），入库后进 metadata
 * @param title   标题（英雄名/装备名），进 metadata 供引用溯源
 * @param content 正文（原始全文，消费端负责分块）
 */
public record IngestDocument(String docId, String source, String title, String content) {
}
