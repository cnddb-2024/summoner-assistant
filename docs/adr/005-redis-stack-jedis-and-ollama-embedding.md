# ADR 005：向量库 = Redis Stack（强制 Jedis）+ Embedding = Ollama 本地 bge

日期：2026-12-05 · 状态：已采纳

## 决策 1：Redis Stack 作向量库

- **为什么选 Redis**：与短期记忆、长期画像、网关限流共用同一 Redis 基建，微服务运维面最小；前置教程体系（T6 语义缓存、vectordbs-redis 镜像）已验证 2.0.1 接线；HNSW + metadata filter 满足知识库需求。
- **放弃 pgvector**：需另引 PostgreSQL；**放弃 Qdrant**：独立中间件多一个运维单元。
- **代价**：Redis Stack 镜像较社区版大（含 RediSearch）；向量检索走内存，语料规模上限受内存约束（学习项目 <1k chunks 无虞）。

### 坑点（冒烟实测，价值高）

1. **RedisVectorStoreAutoConfiguration 强制 Jedis**：`vectorStore` bean 方法要求 `JedisConnectionFactory` 参数。Boot 4 的 `RedisConnectionFactory` 是 `@ConditionalOnMissingBean`——Lettuce 在 classpath 就赢得工厂创建且类型不匹配直接启动失败。
   **解法**（T6 实证）：`spring-boot-starter-data-redis` 排除 `io.lettuce:lettuce-core`，强制 Boot JedisConnectionConfiguration 建工厂。
2. **工厂配置来自 spring.data.redis.\*，不是 vectorstore.uri**：`spring.ai.vectorstore.redis.uri` 属性不喂给自动装配的工厂——带密码环境必须同时配 `spring.data.redis.host/port/password`，否则模块命令报 `ERR unknown command 'FT._LIST'`（Redis 8 对未授权连接隐藏模块命令的真实语义）。
3. **必须 Redis Stack 镜像**（redis/redis-stack-server，含 RediSearch 模块）；社区版 Redis 启动即失败于 `FT._LIST`。

## 决策 2：Embedding = Ollama 本地 quentinz/bge-large-zh-v1.5（1024 维）

- **当前版本有什么**：spring-ai-starter-model-ollama 开箱 EmbeddingModel。
- **为什么不用 OpenAI 兼容端点做 embedding**：DeepSeek 官方明确无 embedding API（springai2-demo T12 application.properties 注释实证）；第三方兼容端点需额外 key。
- **代价**：依赖本机 Ollama 与模型；切换 embedding 模型需重建向量索引（维度绑定）。
- **降级路径**：embedding 不可达 → 攻略检索返回"检索服务不可用"信号文本，模型声明未经知识库核对；其余 Agent 链路不受影响。
