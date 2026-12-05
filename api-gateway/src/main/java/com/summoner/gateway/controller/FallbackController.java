package com.summoner.gateway.controller;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.Map;

/**
 * 熔断降级端点（教程 4.2 同构：fallbackUri forward 到本控制器）。
 *
 * <p>chat 降级必须返回 SSE 形态（text/event-stream 的 Flux）——与正常链路
 * 同 content-type，前端打字机无需特判；rag 降级返回 JSON。</p>
 */
@RestController
public class FallbackController {

    @GetMapping(value = "/fallback/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> chatFallback() {
        return Flux.just("客服服务暂时不可用（熔断降级）：请稍后再试，或检查 chat-service / DeepSeek API 状态。");
    }

    @GetMapping("/fallback/rag")
    public Map<String, Object> ragFallback() {
        return Map.of("status", "degraded", "message", "检索服务暂时不可用（熔断降级）");
    }
}
