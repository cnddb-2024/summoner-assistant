package com.summoner.mcp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 业务工具统一 MCP 出口（STREAMABLE 传输，端点 /mcp）。
 *
 * <p>三类工具全部经 MCP 协议发布，chat-service 以 MCP client 消费（跨进程，
 * 对齐 acceptance 的"MCP 工具暴露"与面试考点"MCP vs Function Call"）：</p>
 * <ul>
 *   <li>RiotTools：Riot 官方 API 动态数据（召唤师/排位/战绩）</li>
 *   <li>DDragonTools：Data Dragon 官方 CDN 静态数据（英雄/装备/符文，免 key）</li>
 *   <li>KnowledgeBaseTools：知识库检索（内部 OpenFeign 调 rag-service）</li>
 * </ul>
 *
 * <p>无业务模型依赖——本服务不接 LLM，是纯协议 + 工具执行服务。</p>
 */
@SpringBootApplication
@EnableFeignClients
public class McpServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(McpServerApplication.class, args);
    }
}
