package com.summoner.chat;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 客服编排核心（spec 4.2）：意图分类（结构化输出）→ Supervisor 委派领域 Agent
 * → Tool Calling Loop（MCP 工具）→ SSE 流式回答。
 *
 * <p>多 Agent 形态选型（ADR 3.3）：纯 Spring AI 一跳路由 + 领域 Agent，
 * 不引 spring-ai-alibaba graph——无多轮 supervisor 循环需求。</p>
 */
@SpringBootApplication
public class ChatServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(ChatServiceApplication.class, args);
    }
}
