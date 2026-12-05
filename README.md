# summoner-assistant

微服务架构的英雄联盟游戏信息智能客服系统。用户在 op.gg 风格页面右下角唤起助手，系统经 LLM 意图路由委派领域 Agent，结合多轮记忆、Agentic RAG 知识库、真实游戏数据接口，以 SSE 流式输出回答。

> 版本基线：Spring AI 2.0.1 GA / Spring Boot 4.1.1 / Java 21 / Spring Cloud 2025.1.5 / Spring Cloud Alibaba 2025.1.0.0

## 架构总览

```
Browser（op.gg 风格静态页 + 助手弹窗，SSE fetch 流式）
        │ http://localhost:8080
api-gateway ──── 路由 / SSE 透传 / Redis 令牌桶限流 / Resilience4j 熔断
   │ lb://（Nacos 发现）
   ├── chat-service    意图分类（结构化输出）→ Supervisor 委派 4 领域 Agent
   │                   短期记忆（Redis ChatMemory）+ 长期画像（Redis Hash）+ SSE
   │                        │ MCP client（STREAMABLE /mcp）
   │                        ▼
   │                   mcp-server   @McpTool 工具出口（Riot API / Data Dragon / 知识库检索）
   │                        │ OpenFeign
   │                        ▼
   │                   rag-service  RedisVectorStore 检索（Ollama bge-large-zh-v1.5 嵌入）
   ├── rag-service（检索直连）
   └── ingest-worker   RabbitMQ 异步入库（分块→嵌入→向量库，幂等/重试/DLQ）

基础设施：Nacos / Redis Stack（向量+记忆+限流）/ RabbitMQ / Zipkin / Prometheus / Grafana
模型：DeepSeek API（chat）+ Ollama 本地（embedding）
```

详细选型论证（含立项三问）见 [docs/architecture.md](docs/architecture.md)；决策记录见 [docs/adr/](docs/adr/)；验收自查见 [docs/acceptance.md](docs/acceptance.md)。

## 快速启动

### 0. 前置条件

- Java 21、Maven（自带 wrapper）
- Docker（跑基础设施）或已有 Nacos/Redis Stack 实例
- 本机 Ollama + 中文嵌入模型：`ollama pull quentinz/bge-large-zh-v1.5`
- DeepSeek API key（环境变量 `DEEPSEEK_API_KEY`）
- 可选：Riot dev key（环境变量 `RIOT_API_KEY`，24h 有效，[developer.riotgames.com](https://developer.riotgames.com) 注册）

### 1. 基础设施

```bash
docker compose -f deploy/docker-compose.yml up -d
# nacos 8848 · redis-stack 6379 · rabbitmq 5672/15672 · zipkin 9411 · prometheus 9090 · grafana 3000
```

已有环境时，用启动参数覆盖地址（见"环境覆盖"）。

### 2. 构建与启动（顺序：mcp-server → rag-service → ingest-worker → chat-service → api-gateway）

```bash
./mvnw -q -DskipTests package

# Windows PowerShell 示例（每个服务一个终端）
$env:DEEPSEEK_API_KEY="sk-xxx"
java -jar mcp-server/target/mcp-server-0.0.1-SNAPSHOT.jar
java -jar rag-service/target/rag-service-0.0.1-SNAPSHOT.jar
java -jar ingest-worker/target/ingest-worker-0.0.1-SNAPSHOT.jar
java -jar chat-service/target/chat-service-0.0.1-SNAPSHOT.jar
java -jar api-gateway/target/api-gateway-0.0.1-SNAPSHOT.jar
```

### 3. 建知识库语料（RAG）

```bash
curl -X POST http://localhost:8080/api/ingest/seed
# 从 Data Dragon 拉取 ~420 条英雄/装备文案，经 RabbitMQ 异步入库（毫秒级返回）
```

### 4. 打开页面

浏览器访问 <http://localhost:8080>，右下角圆形按钮唤起助手：

- "看看 Faker 的战绩"（需 RIOT_API_KEY）
- "剑圣打野怎么出装"（Agentic RAG + 引用溯源）
- "无尽之刃什么效果"（Data Dragon 实时数据）
- "精密系符文有哪些"（Data Dragon 实时数据）

## 环境覆盖（地址/密码/大区）

所有外部地址默认 `localhost`，可用 `--spring.*` 启动参数或本地覆盖文件（`application-local.properties`，已 gitignore）调整：

```properties
# 示例：Nacos/Redis/Zipkin 指向远程环境（Redis Stack 需密码）
spring.cloud.nacos.discovery.server-addr=192.168.56.10:8848
spring.data.redis.host=192.168.56.10
spring.data.redis.password=xxx
spring.ai.vectorstore.redis.uri=redis://:xxx@192.168.56.10:6379
management.tracing.export.zipkin.endpoint=http://192.168.56.10:9411/api/v2/spans
# Riot 大区切换（默认 EUW）
riot.platform-base-url=https://kr1.api.riotgames.com
riot.regional-base-url=https://asia.api.riotgames.com
```

## 服务端口与接口

| 服务 | 端口 | 关键接口 |
|---|---|---|
| api-gateway | 8080 | `POST /api/chat/stream`（SSE）、`GET /api/rag/search`、`POST /api/ingest/*`、`/`（静态页） |
| chat-service | 8081 | `POST /api/chat/stream`、`GET /api/chat/health` |
| rag-service | 8082 | `GET /api/rag/search?q=&topK=` |
| mcp-server | 8083 | MCP STREAMABLE 端点 `/mcp`（5 个 @McpTool） |
| ingest-worker | 8084 | `POST /api/ingest/docs`、`POST /api/ingest/seed`、`GET /api/ingest/status` |

## 可观测性

- **链路**：Zipkin <http://localhost:9411>（trace 穿 gateway → chat → mcp → rag；RAG 检索可见 `embedding` + `redis query` 子 span）
- **指标**：Prometheus <http://localhost:9090>（gen_ai token 用量/操作计数 + JVM 指标，采集配置 `deploy/prometheus/prometheus.yml`）
- **看板**：Grafana <http://localhost:3000>（admin/admin，添加 Prometheus 数据源 `http://prometheus:9090`）

## 已知边界

- **Riot dev key**：24h 过期需续签；未配置时战绩工具返回明确提示文本，其余链路不受影响
- **RabbitMQ 未部署时**：`/api/ingest/*` 不可用（可观测降级），聊天/检索主链路不受影响
- **chat-service 启动顺序**：MCP client 惰性握手（initialized=false），mcp-server 可晚于 chat-service 启动，首个请求自动接上工具
- **DeepSeek key 未配置**：服务可启动，聊天请求报错明示

## License

仅供学习演示使用。游戏数据来自 Riot Games 官方公开接口（Riot API / Data Dragon）。
