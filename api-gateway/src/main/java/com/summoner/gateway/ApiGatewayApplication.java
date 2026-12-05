package com.summoner.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

/**
 * 统一入口网关（决策日志 #04 体系：Gateway + Resilience4j）。
 *
 * <p>路由三条（lb:// 服务名路由，Nacos 发现），下游服务保留 /api 全路径、
 * 网关不剥前缀（路径规范单一，S2S 直连与经网关同一套路径）：chat（SSE 主链路，
 * 令牌桶限流 + 熔断）、rag（熔断护航）、ingest（异步入库入口）。</p>
 *
 * <p>路由用 Java DSL（A6 demo 用 properties 形态，两者等价；DSL 与 fallback
 * 代码同模块便于对照）。</p>
 */
@SpringBootApplication
public class ApiGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(ApiGatewayApplication.class, args);
    }
}

@Configuration
class GatewayConfig {

    @Bean
    public RouteLocator routes(RouteLocatorBuilder builder) {
        return builder.routes()
                // 聊天主链路：令牌桶限流 + 熔断（SSE 透传；TimeLimiter 300s 防长回答被杀）
                .route("chat-service", r -> r.path("/api/chat/**")
                        .filters(f -> f
                                .requestRateLimiter(cfg -> cfg
                                        .setRateLimiter(redisRateLimiter())
                                        .setKeyResolver(ipKeyResolver()))
                                .circuitBreaker(cb -> cb.setName("chatCB")
                                        .setFallbackUri("forward:/fallback/chat")))
                        .uri("lb://chat-service"))
                // 检索直连（管理/调试用；生产检索经 mcp-server 工具链）
                .route("rag-service", r -> r.path("/api/rag/**")
                        .filters(f -> f.circuitBreaker(cb -> cb.setName("ragCB")
                                .setFallbackUri("forward:/fallback/rag")))
                        .uri("lb://rag-service"))
                // 入库请求（异步解耦入口，无需熔断——业务可重试）
                .route("ingest-worker", r -> r.path("/api/ingest/**")
                        .uri("lb://ingest-worker"))
                .build();
    }

    /** 令牌桶：replenishRate=5 token/s，burst=10（DeepSeek 配额保护演示口径） */
    @Bean
    public RedisRateLimiter redisRateLimiter() {
        return new RedisRateLimiter(5, 10);
    }

    /** 限流 key：客户端 IP（演示口径；生产可换 userId/token 身份键） */
    @Bean
    public KeyResolver ipKeyResolver() {
        return exchange -> Mono.justOrEmpty(exchange.getRequest().getRemoteAddress())
                .map(addr -> addr.getAddress().getHostAddress())
                .defaultIfEmpty("unknown");
    }
}
