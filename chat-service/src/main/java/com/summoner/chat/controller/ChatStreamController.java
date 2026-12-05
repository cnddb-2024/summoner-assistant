package com.summoner.chat.controller;

import com.summoner.chat.agent.AgentRegistry;
import com.summoner.chat.agent.AgentRegistry.DomainAgent;
import com.summoner.chat.intent.IntentClassifier;
import com.summoner.chat.intent.IntentClassifier.RouteDecision;
import com.summoner.chat.memory.UserProfileService;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

/**
 * 流式客服端点（SSE）：POST /api/chat/stream（fetch 流式读取，网关透传）。
 *
 * <p>时序（architecture.md §4）：画像注入 → 意图分类 → Supervisor 委派 →
 * 领域 Agent 工具循环 → Flux&lt;String&gt; SSE 逐 token 流出 → 收尾写画像。</p>
 *
 * <p>记忆挂载：MessageChatMemoryAdvisor（官方 2.0 写法）读取与写回都经
 * ChatMemory → RedisChatMemoryRepository；conversationId 用请求期 advisor 参数传入。</p>
 */
@RestController
public class ChatStreamController {

    private final IntentClassifier classifier;
    private final AgentRegistry registry;
    private final UserProfileService profiles;
    private final MessageChatMemoryAdvisor memoryAdvisor;

    public ChatStreamController(IntentClassifier classifier,
                                AgentRegistry registry,
                                UserProfileService profiles,
                                MessageChatMemoryAdvisor memoryAdvisor) {
        this.classifier = classifier;
        this.registry = registry;
        this.profiles = profiles;
        this.memoryAdvisor = memoryAdvisor;
    }

    @PostMapping(value = "/api/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> stream(@RequestBody ChatRequest request) {
        String conversationId = request.conversationId() == null || request.conversationId().isBlank()
                ? "default" : request.conversationId();
        String userId = request.userId() == null || request.userId().isBlank()
                ? "guest" : request.userId();

        // 1. 意图分类 + 指代消解（Supervisor 路由决策）
        RouteDecision decision = classifier.classify(request.message());
        DomainAgent agent = registry.route(decision.route());

        // 2. system prompt = 领域人设 + 长期画像（显式注入，长期记忆增强）
        String profileBlock = profiles.loadProfileBlock(userId);
        String systemText = agent.systemPrompt()
                + (profileBlock.isBlank() ? "" : "\n\n" + profileBlock)
                + "\n\n【当前时间语境】2026 年。回答用简体中文。";

        // 3. 委派领域 Agent：MCP 工具回调请求期解析（惰性，容忍 mcp-server 晚启动）
        List<ToolCallback> tools = registry.resolveTools(agent);
        StringBuilder answerBuffer = new StringBuilder();

        return registry.builder().build().prompt()
                .system(systemText)
                .user(request.message())
                .tools(tools.toArray())
                .advisors(memoryAdvisor)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                .stream()
                .content()
                .doOnNext(answerBuffer::append)
                .doOnComplete(() -> {
                    // 4. 收尾：长期画像抽取（虚拟线程异步，不阻塞 SSE 关闭）
                    String answer = answerBuffer.toString();
                    Thread.startVirtualThread(() -> profiles.extractAsync(userId, request.message(), answer));
                });
    }

    @GetMapping("/api/chat/health")
    public Map<String, Object> health() {
        return Map.of("service", "chat-service", "status", "ok");
    }

    /** SSE 请求体 */
    public record ChatRequest(String conversationId, String userId, String message) {
    }
}
