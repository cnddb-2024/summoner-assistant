# 验收自查报告

> 对照 spec.md §2 验收标准逐条自查。自查日期：2026-12-05。
> 证据类型：`[编译]` mvn 构建输出 / `[冒烟]` 本机端到端实测（DeepSeek + VM 基础设施 + Zipkin trace）/ `[代码]` 源码位置。

## 一、可运行 demo（spec 验收 1）

### 1.1 微服务架构

| 项 | 状态 | 证据 |
|---|---|---|
| 5 服务 + Nacos 注册发现 | ✅ | 五端口 8080-8084 全部 OPEN `[冒烟]`；服务注册 Nacos（192.168.56.10:8848 实测）`[冒烟]` |
| 网关统一入口 | ✅ | [ApiGatewayApplication.java](../api-gateway/src/main/java/com/summoner/gateway/ApiGatewayApplication.java)：chat/rag/ingest 三路由 lb:// |
| 服务间声明式调用 | ✅ | [KnowledgeBaseTools.java](../mcp-server/src/main/java/com/summoner/mcp/tool/KnowledgeBaseTools.java) `@FeignClient("rag-service")` `[代码]` |

### 1.2 四大硬性能力（acceptance 逐条）

| 能力 | 状态 | 证据 |
|---|---|---|
| 意图路由 | ✅ | [IntentClassifier.java](../chat-service/src/main/java/com/summoner/chat/intent/IntentClassifier.java)：LLM 结构化输出（entity）四路由 + 指代消解；冒烟实测"你好"→CHITCHAT、"无尽之刃"→ITEMS_RUNES、"剑圣出装"→CHAMPION_GUIDE `[冒烟]` |
| 多轮记忆 | ✅ | 短期：[RedisChatMemoryRepository](../chat-service/src/main/java/com/summoner/chat/memory/RedisChatMemoryRepository.java)（官方 ChatMemoryRepository SPI + MessageWindowChatMemory 窗口）；长期：[UserProfileService](../chat-service/src/main/java/com/summoner/chat/memory/UserProfileService.java)（Redis Hash 画像 + 回答后异步抽取）；同 conversationId 三轮冒烟上下文连贯 `[冒烟]` |
| 流式 SSE | ✅ | [ChatStreamController.java](../chat-service/src/main/java/com/summoner/chat/controller/ChatStreamController.java) Flux\<String\> + text/event-stream；网关透传实测逐 token `data:` 帧 `[冒烟]`；Redis 令牌桶限流（RedisRateLimiter 5/10）+ 熔断（chatCB TimeLimiter 300s 防长回答误杀）配置 [application.properties](../api-gateway/src/main/resources/application.properties) |
| 工具调用 | ✅ | MCP 工具 5 个（Riot 战绩 2 + DDragon 静态 3）+ 知识库检索 1 个，全部 STREAMABLE /mcp 发布；"无尽之刃"实测返回真实 16.23.1 数据（+75 攻击力/+25% 暴击/+30% 暴伤，2500 金）`[冒烟]` |

### 1.3 范围增强（spec §2 定案，七项前置知识全落地）

| 项 | 状态 | 证据 |
|---|---|---|
| Agentic RAG | ✅ | 检索为 MCP 工具由模型自主决策（4.2.1）；Zipkin 实证检索链 span：`http get /api/rag/search → embedding(Ollama) → redis query(RediSearch KNN)` `[冒烟]`；空库时模型收敛"知识库暂无该内容"话术 `[冒烟]` |
| MCP 工具暴露 | ✅ | [mcp-server](../mcp-server/src/main/java/com/summoner/mcp/) 独立 MCP server（spring-ai-starter-mcp-server-webmvc，protocol=STREAMABLE）；chat-service 为 MCP client，工具按 Agent 子集挂载 `[代码]` |
| RabbitMQ 异步入库 | ⚠️ 代码完成，本环境未 E2E | 拓扑/幂等/DLQ 齐备 [IngestConsumer.java](../ingest-worker/src/main/java/com/summoner/ingest/service/IngestConsumer.java)：确定性 chunk ID 向量层幂等 + Redis done 标记 + 监听器重试 3 次 → DLX/DLQ；**本机与 VM 均无 RabbitMQ 实例**，`deploy/docker-compose.yml` 一键可起，入队接口已通到 MQ 发布边界 |
| Micrometer 追踪 | ✅ | 五服务 zipkin starter + prometheus registry；Zipkin API 实查 rag-service trace 5 条 `[冒烟]`；Prometheus 采集配置 [prometheus.yml](../deploy/prometheus/prometheus.yml) |
| Supervisor 多 Agent | ✅ | [AgentRegistry.java](../chat-service/src/main/java/com/summoner/chat/agent/AgentRegistry.java)：4 领域 Agent（战绩/攻略/装备符文/闲聊）各自 system prompt + MCP 工具子集，一跳委派（ADR 003 论证不引 graph） |
| Redis 向量检索 | ✅ | [RagSearchController](../rag-service/src/main/java/com/summoner/rag/controller/RagSearchController.java)：RedisVectorStore + SearchRequest；实测空库返回 `[]`（未找到证据语义）`[冒烟]` |
| 双记忆 | ✅ | 见 1.2 多轮记忆行 |

### 1.4 版本基线合规

- Spring AI 2.0.1 GA（父 pom `[编译]`），与 springai2-demo 主线同基线；AI 代码全部 2.0.1 API
- 断言三级验证链全程执行：`MessageChatMemoryAdvisor` 包名（chat.memory→chat.client.advisor，jar tf 实证）、`@McpTool` 包名（org.springframework.ai.mcp.annotation，demo A2 实证）、Boot 4 starter-web 不含 restclient（jar pom 实证）→ `spring-boot-starter-restclient`、RedisVectorStore 强制 Jedis（autoconfigure 参数 + T6 实证解法）
- 开箱优先：ChatMemory 窗口（MessageWindowChatMemory）、向量库（RedisVectorStore）、MCP（server/client starter）、限流（RedisRateLimiter）、熔断（Resilience4j starter）全部官方开箱；自研仅两处薄层（Redis 记忆仓储 ~50 行 + 画像抽取，均有 ADR）

## 二、独立 GitHub 仓库与文档（spec 验收 2）

| 项 | 状态 | 证据 |
|---|---|---|
| 仓库 summoner-assistant | 待归档 | 归档步骤见 spec §6（目录改名 + push 后勾选） |
| README | ✅ | [README.md](../README.md)：简介/架构图/快速启动/环境覆盖/接口表/可观测性/已知边界 |
| architecture.md | ✅ | [docs/architecture.md](architecture.md)：9 项选型对比含立项三问、数据流时序、降级矩阵 |
| adr/* | ✅ | 6 个决策记录（见下） |
| acceptance.md | ✅ | 本文件 |

## 三、架构口述能力（spec 验收 3）

每个选型的"理由/放弃/代价"分布在 architecture.md §3 与 ADR；面试口径要点：

1. **为什么 Agentic RAG 不用固定管道**——多轮指代消解是客服场景刚需，固定管道原句直查必失败（ADR 004）
2. **为什么自研 Redis 记忆仓储**——2.0.1 无 Redis 开箱 starter，基建统一 Redis（ADR 002）
3. **为什么不用 Spring AI Alibaba graph**——一跳路由无循环需求，负资产（ADR 003）
4. **DeepSeek 无 embedding API 怎么办**——Ollama 本地 bge（ADR 005）
5. **Redis Stack 强制 Jedis 的坑**——autoconfigure 要求 JedisConnectionFactory，Lettuce 必须排除（ADR 005）
6. **Boot 4 模块化**——starter-web 不带 restclient/zipkin 变 spring-boot-starter-zipkin 键名迁移（ADR 006）

## 四、遗留与环境缺口

| 项 | 说明 | 影响 |
|---|---|---|
| RabbitMQ E2E | 本机无 docker CLI、VM 无 RabbitMQ；代码+拓扑+幂等+DLQ 完成，compose 就绪 | 入库链路需一键 compose 后验证 |
| Riot API key | 用户未注册 dev key | 战绩工具未实测；错误路径已有结构化降级文本 |
| GitHub push | 归档步骤待执行（用户确认改名时机后） | spec 验收 2 的仓库项 |
