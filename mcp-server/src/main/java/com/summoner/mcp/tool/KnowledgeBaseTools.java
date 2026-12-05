package com.summoner.mcp.tool;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * 知识库检索工具（Agentic RAG 的检索动作，英雄攻略 Agent 消费）。
 *
 * <p>内部经 OpenFeign 声明式调用 rag-service（服务名路由，Nacos + LoadBalancer），
 * 对外以 MCP 工具发布——rag-service 本身不是 MCP server，工具出口统一收口
 * 在本服务（架构上"工具协议层"与"检索能力层"分离）。</p>
 *
 * <p>返回语义遵循 A10"质量信号"纪律：查不到时返回明确的"未找到证据：…"
 * 而非空串——模型据此换词重检或收敛拒答，不会误判工具故障。</p>
 */
@Component
public class KnowledgeBaseTools {

    private final RagServiceClient rag;

    public KnowledgeBaseTools(RagServiceClient rag) {
        this.rag = rag;
    }

    @McpTool(description = "在英雄攻略知识库中检索：语料含英雄攻略、出装思路、符文搭配。回答攻略/玩法/出装思路类问题时使用；装备属性与符文名称的直接查询请用 get_items/get_runes（静态数据更准）。查询词应是自包含的检索问题（消解指代），如\"剑圣打野出装思路\"。")
    public String search_knowledge_base(
            @McpToolParam(description = "自包含检索查询（一个明确的检索问题）", required = true)
            String query,
            @McpToolParam(description = "返回片段数，1-5，默认 3") Integer topK) {
        int k = topK == null || topK < 1 ? 3 : Math.min(topK, 5);
        try {
            List<RagSearchResult> results = rag.search(query, k);
            if (results == null || results.isEmpty()) {
                return "未找到证据：知识库中没有与「" + query + "」相关的内容";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("检索到 ").append(results.size()).append(" 条相关片段：\n");
            for (RagSearchResult r : results) {
                sb.append("── 片段（来源 ").append(r.source())
                  .append("｜").append(r.title())
                  .append("｜相关度 ").append(String.format("%.2f", r.score()))
                  .append("）\n").append(r.content()).append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            return "检索服务不可用：" + e.getMessage() + "（rag-service 未启动或向量库故障）——请基于已知知识回答并声明未经知识库核对";
        }
    }

    /** OpenFeign 声明式客户端：服务名路由（rag-service 注册于 Nacos），路径与 rag-service 控制器一致 */
    @FeignClient(name = "rag-service")
    interface RagServiceClient {

        @GetMapping("/api/rag/search")
        List<RagSearchResult> search(@RequestParam("q") String q, @RequestParam("topK") int topK);
    }

    /** 检索结果 DTO（字段名与 rag-service RagSearchController 对齐） */
    record RagSearchResult(String content, String source, String title, double score) {
    }
}
