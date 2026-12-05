package com.summoner.rag.controller;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 检索 API（GET /api/rag/search）：mcp-server 的 search_knowledge_base 工具内部调用
 * （OpenFeign 直连同一路径），网关侧路由 /api/rag/** 不剥前缀同路径透传。
 *
 * <p>返回字段与 mcp-server 格式化对齐：content（正文）、source（来源域，
 * 如 ddragon-champion / riot-guide）、title（条目标题）、score（相似度 0-1）。
 * 2.0.1 相似度口径：RedisVectorStore 返回 Document#getScore()（similarity，越高越相关）。</p>
 */
@RestController
public class RagSearchController {

    private final VectorStore vectorStore;

    public RagSearchController(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
    }

    @GetMapping("/api/rag/search")
    public List<SearchResult> search(
            @RequestParam("q") String query,
            @RequestParam(value = "topK", defaultValue = "3") int topK) {
        int k = Math.max(1, Math.min(topK, 10));
        List<Document> docs = vectorStore.similaritySearch(
                SearchRequest.builder().query(query).topK(k).build());
        return docs.stream()
                .map(d -> new SearchResult(
                        d.getText() == null ? "" : d.getText(),
                        String.valueOf(d.getMetadata().getOrDefault("source", "unknown")),
                        String.valueOf(d.getMetadata().getOrDefault("title", "")),
                        d.getScore()))
                .toList();
    }

    /** 检索结果 DTO（Jackson 3 序列化，字段名即 mcp-server 消费口径） */
    public record SearchResult(String content, String source, String title, double score) {
    }
}
