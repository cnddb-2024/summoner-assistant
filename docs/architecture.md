# 架构设计：summoner-assistant

> 需求正本见 [spec.md](./spec.md)。本文档记录选型对比（含立项三问）、模块划分与数据流。
> 版本/能力断言遵循三级验证链（本地镜像 → 官网 → jar 实证），关键断言标注凭证来源。

## 1. 总体架构

```
┌─────────────────────────────────────────────────────────────────────┐
│  Browser                                                            │
│  op.gg 风格静态页（api-gateway 内 static 资源） + 右下角助手弹窗      │
│  fetch POST 流式读取（SSE, text/event-stream）                       │
└───────────────┬─────────────────────────────────────────────────────┘
                │ http://localhost:8080
┌───────────────▼───────────────┐
│  api-gateway :8080            │  Spring Cloud Gateway (WebFlux)
│  · 统一路由 lb://svc          │  Spring Cloud 2025.1.5
│  · SSE 透传（不缓冲）         │  + Resilience4j 熔断
│  · Redis 令牌桶限流           │  + Nacos 服务发现
└───┬──────────┬─────────┬──────┘
    │          │         │
    │ /api/chat│/api/rag │/api/ingest
┌───▼────────┐ ┌───▼───────┐ ┌──▼──────────┐      ┌──────────────────┐
│chat-service│ │rag-service│ │ingest-worker│      │ mcp-server :8083 │
│:8081       │ │:8082      │ │:8084        │      │ @McpTool 工具出口 │
│意图路由     │ │Redis      │ │RabbitMQ 消费│◄─MQ──│ · Riot 战绩工具   │
│Supervisor  │ │VectorStore│ │分块→嵌入→入库│      │ · DDragon 静态数据│
│4 领域Agent │ │检索 API   │ │幂等/重试/DLQ│      │ · search_kb 检索  │
│双记忆+SSE  │ │           │ │             │      └────┬────────┬────┘
└──┬────┬────┘ └────▲──────┘ └──────▲──────┘           │MCP     │HTTP
   │MCP │OpenFeign  │检索           │入库请求           │(STREAMABLE)
   │client│          │              │                   ▼
   │    │      ┌────┴──────────────┴─────┐     Riot API / Data Dragon
   │    └──────► mcp-server（检索工具内调 rag-service）
   │                                 ┌────────────── 基础设施（docker-compose）─────┐
   │                                 │ Nacos:8848  RedisStack:6379  RabbitMQ:5672  │
   │                                 │ Zipkin:9411  Prometheus:9090  Grafana:3000  │
   │                                 └─────────────────────────────────────────────┘
   │            Embedding（Ollama 本机 :11434，bge-large-zh-v1.5）
   └──────────► DeepSeek API（https://api.deepseek.com，chat 模型 deepseek-chat）
```

## 2. 服务清单与端口

| 服务 | 端口 | 职责 | 关键依赖 |
|---|---|---|---|
| api-gateway | 8080 | 统一入口：路由、SSE 透传、令牌桶限流、熔断、静态前端 | spring-cloud-starter-gateway-server-webflux、circuitbreaker-reactor-resilience4j、nacos-discovery、data-redis-reactive |
| chat-service | 8081 | 意图分类（结构化输出）→ Supervisor 委派 4 领域 Agent；短期+长期记忆；SSE 流式 | spring-ai-starter-model-openai、spring-ai-starter-mcp-client、spring-data-redis、openfeign、chat-memory jdbc（窗口内核） |
| rag-service | 8082 | 知识库检索 API：RedisVectorStore similaritySearch + metadata filter | spring-ai-starter-vector-store-redis、spring-ai-starter-model-ollama（embedding）、nacos-discovery |
| ingest-worker | 8084 | RabbitMQ 消费：文档解析→分块→嵌入→向库入库；幂等+重试+DLQ | spring-boot-starter-amqp、vector-store-redis、model-ollama、nacos-discovery |
| mcp-server | 8083 | 业务工具统一 MCP 出口（STREAMABLE，/mcp）：战绩/英雄数据/装备符文/知识库检索 | spring-ai-starter-mcp-server-webmvc、nacos-discovery |

基础设施（deploy/docker-compose.yml）：nacos-server v2、redis/redis-stack-server（RediSearch）、rabbitmq:management、zipkin、prometheus、grafana。外部依赖：DeepSeek API key（环境变量 `DEEPSEEK_API_KEY`）、本机 Ollama（embedding 模型 `quentinz/bge-large-zh-v1.5`，1024 维）。

## 3. 关键选型对比与立项三问

### 3.1 Spring AI 基线：2.0.1 GA

- **当前版本有什么**：ChatClient/Advisor 体系、Tool Calling Loop（ToolCallingAdvisor 自动驱动）、结构化输出 entity()、MCP server/client starter（STREAMABLE 默认）、观测体系（gen_ai 指标）。
- **更高 GA 版本有什么**：2.0.2/2.0.3 为补丁版（SemanticCacheAdvisor 收紧、缓存 token 计入 promptTokens，见 upgrade-notes-2.1 镜像记录）；2.1 尚无 GA（M 里程碑不算，ChatMemory→Session Memory 改名全家 deprecated in 3.0）。
- **为什么不用更高版本**：与 springai2-demo 主线（2.0.1）逐字节同基线，学习成果直接复用；2.0.2/2.0.3 差异仅影响语义缓存（本项目未用）；2.1 未 GA 不采。
- 凭证：springai2-demo `docs/springai-official/_manifest.txt`（aligned: 2.0.1，2026-10-17）。

### 3.2 ChatMemory 短期记忆：自研 Redis 仓储（薄层，~50 行）

- **当前版本有什么**：ChatMemory SPI（MessageWindowChatMemory + ChatMemoryRepository 接口）开箱仓储 starter 仅 JDBC（`spring-ai-starter-model-chat-memory-repository-jdbc`，本地 m2 构件清单实证）；无 Redis 开箱 starter。
- **更高 GA 版本有什么**：2.1 把 ChatMemory 改名 Session Memory（API 迁移，无新 Redis 仓储 GA）。
- **为什么不用 JDBC**：本仓库基建记忆/限流/向量库全在 Redis，为短期记忆单引 PostgreSQL 违背运维面最小化；且前置教程体系（Redis 会话记忆与缓存实战）即 Redis 方案。
- **代价**：自研 `RedisChatMemoryRepository implements ChatMemoryRepository`（StringRedisTemplate + JSON 序列化，约 50 行），承担消息序列化与 TTL 责任；窗口淘汰逻辑仍用官方 MessageWindowChatMemory（不自研）。

### 3.3 意图路由/Supervisor：纯 Spring AI 结构化输出（不引 Spring AI Alibaba Graph）

- **当前版本有什么**：2.0.1 `entity()` 结构化输出可直接产出路由决策（枚举字段），配合 `.tools()` 递归 Advisor 实现领域 Agent。
- **参照系有什么**：springai2-demo A3 用 spring-ai-alibaba-graph StateGraph（CompiledGraph/KeyStrategy/条件边），功能全但引入 1.x 线独立生态（SCA graph 2.0.3.0）。
- **为什么不用 graph**：本项目的路由拓扑是"一跳分类 + 单 Agent 作答"，无多轮 supervisor-worker 循环需求（banking-assistant 的 Agent Router 同构：意图识别→路由到领域 Agent→作答即结束）；引 graph 生态换不上的能力是负资产。
- **代价**：无图编排的状态管理、重环防护、并行分支能力；若未来演进为多轮协作需补轮次闸门（学习口径：与 A3 的 supervisorRounds 同构，本项目用 Tool Call 上限兜底）。

### 3.4 RAG：Agentic RAG（Tool Calling Loop）vs 固定管道（QuestionAnswerAdvisor）

见 spec.md 4.2.1。补充实现口径：检索动作 = MCP 工具 `search_knowledge_base`（mcp-server 提供，内部调 rag-service），英雄攻略 Agent 以 `.tools()` 挂载后由框架自动驱动"是否检索/改写查询/多轮检索/评估后作答"循环。
- **代价**：每轮检索前多一次 LLM 决策（延迟+token）；模型可能"该查不查"，用工具 description（明确何时调用）+ 提示词边界 + Tool Call 上限（默认 40/150，tools.md jar 实证）三层兜底。

### 3.5 向量库：Redis Stack（RediSearch）vs pgvector vs Qdrant

- **为什么选 Redis**：与短期记忆、长期画像、网关限流共用同一 Redis 基建，微服务运维面最小；前置教程体系（T6 语义缓存、vectordbs-redis 镜像）已验证 RedisVectorStore 2.0.1 接线；HNSW + metadata filter 满足知识库检索需求。
- **放弃 pgvector**：需另引 PostgreSQL；放弃 Qdrant：独立中间件多一个运维单元（本地 m2 虽有 starter，但基建分散）。
- **代价**：Redis Stack 镜像较社区版大（含 RediSearch 模块）；向量检索走内存，语料规模上限受 Redis 内存约束（学习项目规模 <1k chunks 无虞）。

### 3.6 Embedding：Ollama 本地 bge-large-zh-v1.5（1024 维）

- **当前版本有什么**：spring-ai-starter-model-ollama 开箱 EmbeddingModel。
- **为什么不用 OpenAI 兼容端点做 embedding**：DeepSeek 官方明确无 embedding API（springai2-demo T12 application.properties 注释实证：真连 /embed 404）；第三方兼容端点（SiliconFlow 等）需额外 key 且成本不可控。
- **代价**：依赖本机 Ollama 与已拉取模型；中文语料用 bge-large-zh-v1.5（1024 维）为既成事实，切换模型需重建向量索引。
- **降级路径**：embedding 不可达时，chat-service 的意图路由/闲聊/战绩链路不受影响，仅攻略检索降级为"未找到证据"话术。

### 3.7 MCP 工具暴露：STREAMABLE + @McpTool

- 协议：`spring.ai.mcp.server.protocol=STREAMABLE`（2.0 默认，SSE 键全 deprecated，jar metadata 实证）；端点 `/mcp`。
- 注解：`@McpTool`/`@McpToolParam` 包名为 `org.springframework.ai.mcp.annotation`（2.0.1 实证；1.1 教程旧包名 `org.springframework.ai.tool.annotation` 是本地 @Tool，两者不是一回事——本地工具用后者，跨进程工具用前者）。
- chat-service 为 MCP client（`spring-ai-starter-mcp-client`，streamable-http 连接），发现的工具自动包装为 ToolCallback（toolcallback.enabled 默认 true）；各领域 Agent 按工具名子集挂载。
- **代价**：MCP 客户端需要 mcp-server 地址可达（直连 URL，不走 lb://——MCP client 无服务发现集成）；工具调用多一跳 HTTP。

### 3.8 链路追踪：Zipkin（Boot 4 原生 starter）vs Tempo

- **当前版本有什么**：Boot 4 模块化后 `spring-boot-starter-zipkin` 直接可用（Brave tracer，键名 `management.tracing.export.zipkin.endpoint`，旧 `management.zipkin.tracing.*` 已 error 级废弃——A8 jar 实证）。
- **为什么不用 Tempo**：Tempo 走 OTLP 管线（micrometer-registry-otlp + otlp 配置），demo A8/t14 双方案中 A8 Zipkin 是 2026-12-04 E2E 实证路径；Tempo 收益主要在大规模 trace 存储与 Grafana 关联，学习项目规模用不上。
- **代价**：Grafana 内 trace 关联弱于 Tempo 栈；Zipkin 单体存储不适合大规模（明确不追求）。

### 3.9 网关与限流熔断：Gateway + Resilience4j + Redis 令牌桶

- 沿决策日志 #04 体系：Spring Cloud Gateway（WebFlux 双栈命名空间 `spring.cloud.gateway.server.webflux.*`，5.x jar metadata 实证）+ Resilience4j（reactor 版，网关响应式栈专用）。
- 限流：内置 RedisRateLimiter（`spring-cloud-gateway-server-webflux` + `spring-boot-starter-data-redis-reactive`），令牌桶算法，按路由 key 限流——保护 DeepSeek 配额与下游服务。
- **放弃 Sentinel**：决策日志 #04 已论证（Resilience4j 与 Spring Cloud 官方集成更深、社区主线；Sentinel 控制台功能强但引 Alibaba 双生态）。
- **代价**：Resilience4j 无控制台（观察靠 actuator metrics + Grafana）；CircuitBreaker 过滤器对 SSE 长流需调大 TimeLimiter（聊天路由 300s），否则长回答被误杀。

## 4. 数据流：一次提问的完整时序

```
1. 用户在助手弹窗输入"看我最近的战绩怎么样"
2. POST /api/chat/stream {conversationId, userId, message} → api-gateway
   （Redis 令牌桶按 userId 限流 → lb://chat-service）
3. chat-service：
   a. 长期记忆：读 Redis 用户画像（哈希 userId）注入 system prompt
   b. 短期记忆：MessageWindowChatMemory 从 Redis 仓储加载会话历史（窗口裁剪）
   c. 意图分类：ChatClient.entity(IntentRoute) → MATCH_HISTORY（战绩）
   d. Supervisor 委派战绩 Agent（.tools(riot 工具回调) + 专属 system prompt）
   e. Tool Calling Loop：模型调 get_summoner_info → get_ranked_info → 收敛
      （工具经 MCP client 调 mcp-server :8083/mcp，mcp-server 调 Riot API）
   f. Flux<String> SSE 逐 token 流出
4. api-gateway SSE 透传（不缓冲、不改写）→ 弹窗打字机渲染
5. 回答完成：chat-service 写回短期记忆（Redis）；
   画像抽取（可配开关）：LLM 结构化输出更新长期画像（常问英雄/段位）
6. 全链路 trace：网关→chat→mcp→rag 每跳 traceparent 串联，Zipkin 可查；
   gen_ai 指标（token 用量/操作计数）进 Prometheus
```

异步入库流（对照）：管理端 POST /api/ingest/docs → ingest-worker 发布消息到 sa.ingest.exchange → 消费者分块 → Ollama 嵌入 → RedisVectorStore.add（metadata: docId/source/title/chunk）→ Redis SETNX 幂等键标记；失败本地重试 3 次后进 DLQ（sa.ingest.dlq）。

## 5. 领域 Agent 划分与工具映射

| Agent | 意图 | 工具（MCP，mcp-server 提供） | 数据源 |
|---|---|---|---|
| 战绩 Agent | MATCH_HISTORY | get_summoner_info、get_ranked_info、get_match_history | Riot API（dev key，代理可达） |
| 英雄攻略 Agent | CHAMPION_GUIDE | search_knowledge_base | RedisVectorStore（语料 = Data Dragon 英雄/装备文案 + Riot 官方攻略） |
| 装备符文 Agent | ITEMS_RUNES | get_champion_detail、get_items、get_runes | Data Dragon CDN（免 key） |
| 闲聊兜底 Agent | CHITCHAT | 无工具 | 纯 LLM |

意图分类输出：`{route: MATCH_HISTORY|CHAMPION_GUIDE|ITEMS_RUNES|CHITCHAT, rewritten: string}`——rewritten 为消解指代后的独立问题（供下游 Agent 与记忆使用）。
已知风险（spec 4.2）：攻略 vs 装备符文语义边界交织，靠分类 prompt 边界规则 + 兜底 Agent 收口；真实提问回归验证后调提示词。

## 6. 降级与可靠性矩阵

| 故障 | 影响 | 降级行为 |
|---|---|---|
| DeepSeek key 缺失/失效 | 全部模型调用 | 启动不阻塞；请求期报错明示（README 注明）；限流熔断保护下游 |
| Riot API 不可达（网络/key 24h 过期） | 战绩工具 | 工具返回结构化错误文本 → Agent 口头致歉并建议稍后再试；其余 Agent 不受影响 |
| Ollama/embedding 不可达 | 攻略检索 | search_knowledge_base 返回"检索服务不可用"信号文本，Agent 收敛话术 |
| rag-service 宕机 | 检索工具 | mcp-server 内调失败 → 同上信号文本；网关熔断（ragCB）在直连 /api/rag/** 时护航 |
| RabbitMQ 不可达 | 异步入库 | 入库请求返回 503；聊天链路不受影响 |
| Redis 不可达 | 记忆/限流/向量 | 全局故障：限流退化为放行（fail-low）+ 记忆报错明示；不静默吞错 |

## 7. 配置与密钥管理

- 所有密钥走环境变量：`DEEPSEEK_API_KEY`（chat）、`RIOT_API_KEY`（mcp-server 战绩工具）；`.properties` 中以 `${VAR:}` 占位，真实值不入库。
- `application-local.properties.example` 提供本机覆盖样例（Nacos/Redis/RabbitMQ 地址、代理），`.gitignore` 排除。
- 无 Nacos 场景退路：网关 SimpleDiscoveryClient 静态实例表配置样例（注释形式保留，demo A6 同构）。
