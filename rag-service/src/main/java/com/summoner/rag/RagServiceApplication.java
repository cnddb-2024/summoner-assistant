package com.summoner.rag;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 知识库检索服务（Agentic RAG 的检索能力层，spec 4.2.1）。
 *
 * <p>职责边界：只做"向量化检索"——查询嵌入 + RedisVectorStore KNN + metadata 过滤，
 * 不做检索编排（是否检索/改写/多轮由 chat-service 的 Agent 决策）。</p>
 */
@SpringBootApplication
public class RagServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(RagServiceApplication.class, args);
    }
}
