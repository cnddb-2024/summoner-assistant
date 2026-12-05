# Spec 终版：summoner-assistant —— LOL 游戏信息智能客服

> 本文件为 spec-brief.md 经三轮需求澄清后的最终版（2026-12-05），是本仓库开发的唯一需求正本。
> 修订记录：2026-12-05 v1.1 —— RAG 升级为 Agentic RAG（4.2.1），模型接入定案 DeepSeek API（4.5）。
> 原始启动包：`java-ai-agent-roadmap/.trae/specs/project-1-smart-customer-service/spec-brief.md`（只读，不再变更）。
> 项目 ID：`project-1-smart-customer-service` · phase=2 · kind=code · 执行规范：`skills/spec-driven-project.md`。

## 1. 项目概述

**一个微服务架构的英雄联盟游戏信息智能客服系统**：用户在模拟 op.gg 的页面右下角唤起助手，系统经 LLM 意图路由委派领域 Agent，结合多轮记忆、Agentic RAG 知识库、真实游戏数据接口，以 SSE 流式输出回答。

- **业务场景定案**：LOL/OP.GG 游戏客服（兴趣驱动 + 真实公开数据接口，零 mock 业务接口）。
- **面试口径**：求职口述时翻译为企业场景智能客服（如内容平台智能助手）；AI Agent 层技能（意图路由/记忆/流式/工具编排/MCP/可靠性治理）完全一致，差异仅在接口。
- **开发目录**：`f:\code\new-project`（开发期不改名，避免沙箱/工作区路径失效）；**完成后改名 `summoner-assistant` 并创建同名 GitHub 仓库 push**。

## 2. 验收标准（对照注册表 acceptance，逐条细化）

1. **可运行 demo**：微服务架构、Spring AI 2.0.1 GA；意图路由 + 多轮记忆 + 流式 SSE + 工具调用四大能力全部落地且可现场演示。
2. **独立 GitHub 仓库** `summoner-assistant`：README / docs/architecture.md / docs/adr/* / docs/acceptance.md 齐全。
3. **架构口述能力**：每个选型决策可口述"选型理由 / 放弃了什么 / 代价是什么"（ADR 逐条支撑）。

**范围增强（本 spec 定案，超出 acceptance 最小集）**：MCP 工具暴露、RabbitMQ 异步文档入库、Micrometer 全链路追踪、**Agentic RAG**、短期+长期双记忆、多 Agent Supervisor 协作——七项前置知识全部落地，对齐学习考核映射表全量考点。

## 3. 版本基线（硬性约束）

- **Spring AI 2.0.1 GA**，对齐凭证：springai2-demo `docs/springai-official/_manifest.txt`（aligned: 2.0.1）。Spring AI 代码一律基于 2.0.1 GA API。
- 技术栈版本对齐 springai2-demo（2026-12-05 已实证）：Spring Boot 4.1.1 / Spring AI 2.0.1 / Java 21 / Spring Cloud BOM 2025.1.5（Gateway 5.0.x 线，2026.0.0 绑 Boot 4.2.0 不采，理由见 springai2-demo api-gateway pom 注释）。
- **断言纪律**（AGENTS.md 强制）：框架能力断言走三级验证链——本地镜像 `docs/springai-official/` → 官网抓取 → jar 实证（`E:\DevCache\m2\repo\org\springframework\ai\`）；冲突以 jar 为准。
- **立项三问**（框架能力类选型必答，写入 architecture.md）：当前版本有什么 / 更高 GA 版本有什么（M 里程碑不算）/ 为什么不用更高版本。
- **开箱优先**：官方有开箱实现禁止手写（如 ChatMemory Redis 仓储、SemanticCache、官方重试）。

## 4. 架构设计决策（三轮问答定案）

### 4.1 微服务拆分：5 服务 + Nacos（对齐 springai2-demo A5-A10 体系）

| 服务 | 职责 |
|---|---|
| `api-gateway` | Spring Cloud Gateway：路由、SSE 透传、Redis 令牌桶限流、Resilience4j 熔断（决策日志 #04 体系） |
| `chat-service` | 客服编排核心：LLM 意图分类（结构化输出）→ Supervisor 委派领域 Agent；短期+长期记忆管理；流式 SSE |
| `rag-service` | 知识库检索服务：Redis VectorStore，向 Agent 暴露检索工具（供 Agentic RAG 调用），支持查询改写后多轮检索 |
| `ingest-worker` | RabbitMQ 异步文档入库：解析 → 向量化 → 入库，幂等消费 + 失败重试 + DLQ |
| `mcp-server` | 业务工具经 MCP 协议暴露（spring-ai-starter-mcp-server-webmvc，@McpTool） |

注册中心 Nacos（容器），服务间 OpenFeign 声明式调用。

### 4.2 意图路由与多 Agent：Supervisor 模式（4 领域 Agent）

- chat-service 内 LLM 结构化输出做意图分类 → Supervisor 委派领域 Agent：
  1. **战绩 Agent**：Riot 官方 API（召唤师信息/排位/战绩）
  2. **英雄攻略 Agent**：**Agentic RAG**（见 4.2.1）
  3. **装备/符文顾问 Agent**：Data Dragon 静态数据实时查询
  4. **闲聊兜底 Agent**：通用对话
- 已知风险：英雄攻略与装备咨询语义边界交织，Supervisor 提示词需明确边界规则；开发时以真实提问回归验证。

### 4.2.1 Agentic RAG（非固定管道 RAG）

区别于 QuestionAnswerAdvisor 式"提问即检索"的固定管道，英雄攻略 Agent 以 Tool Calling Loop 实现 Agentic RAG，**由模型自主决策检索行为**：

1. **自主检索决策**：检索工具（`search_knowledge_base`）注册为 Agent 工具，模型判断是否需要检索、检索什么——闲聊性追问不触发检索，攻略类问题才调用。
2. **查询改写与多轮检索**：模型可对用户原始问题改写为检索查询（消解指代、拆解复合问题），并按首轮结果决定是否换角度再检索（多跳）。
3. **自我评估再作答**：拿到检索结果后评估充分性，不足则补充检索（受 Tool Call 上限约束，见 tools.md 默认 40/150），充分才生成答案。
4. **引用溯源**：答案标注来源文档（语料 chunk 元数据携带来源 URL/标题），对齐 knowledgeops-agent 参照项目"评测与引用溯源"考点。
5. **检索服务边界**：rag-service 只做向量化检索（Redis VectorStore + 相似度 + metadata filter），检索编排逻辑全部在 chat-service 的 Agent 内——服务职责清晰，也让"为什么不用固定 RAG 管道"成为 ADR 面试考点（代价：多一次 LLM 决策轮次的延迟与 token 成本）。

### 4.3 记忆：短期 + 长期双存储（对齐 Redis 官方参照项目）

- 短期：Redis ChatMemory 会话记忆（窗口策略，开箱 Redis 仓储优先）。
- 长期：Redis 持久化用户偏好画像（常问英雄、段位、主打位置等），跨会话生效，双 Advisor 记忆增强。

### 4.4 数据源策略（最真实最全面，分层降级）

1. **Riot 官方动态 API**（developer.riotgames.com，免费 dev key，开发期注册）：召唤师/排位/战绩/英雄熟练度——主力工具数据源。
2. **Data Dragon**（Riot 官方 CDN，免 key）：英雄/装备/符文静态数据——装备符文顾问数据源 + RAG 语料源。
3. **RAG 语料**：Riot 官方英雄攻略/版本说明等构建知识库。
4. **降级路径**：Riot key 失效或网络不可达 → 工具层降级到 Data Dragon/缓存数据，核心链路（意图路由+记忆+流式+RAG）仍可完整演示。
5. 网络前置：Riot API 国内访问需代理环境（用户自备），架构上 API Client 超时+降级兜底。

### 4.5 模型接入：DeepSeek API（用户定案）

- **定案 DeepSeek API**（OpenAI 兼容，支持流式 + 工具调用 + 结构化输出）：`spring-ai-starter-model-openai` 接入，base-url 指向 DeepSeek（具体 base-url/路径前缀按 T12 前缀机制经验开发时联调确认）。
- **API key 由用户后续补充**：配置占位（环境变量 `DEEPSEEK_API_KEY`），未配 key 时应用可启动但模型调用报错——README 快速启动注明。
- DeepSeek 版本选择（deepseek-chat / deepseek-reasoner）配置化，工具调用能力以 deepseek-chat 为默认。

### 4.6 Web UI：op.gg 风格页面 + 右下角助手弹窗

- 单页面模拟 op.gg（静态展示信息即可，随便拉取），右下角小圆点按钮 → 展开弹窗聊天窗口。
- 助手弹窗为**真实流式聊天界面**（SSE 打字机效果、会话列表、多轮上下文）。

### 4.7 部署与可观测性

- 基础设施容器化（docker-compose：Nacos/Redis/RabbitMQ/Prometheus/Tempo/Grafana，对齐 springai2-demo deploy/），应用服务本地 `mvn` 运行。
- Micrometer 全链路追踪：gen_ai 指标 + Trace 贯穿 gateway → chat → rag/工具调用（A8 体系）。

## 5. 仓库结构（交付物）

```
summoner-assistant/
├── README.md                    # 简介、架构图、快速启动、验收对照表
├── docs/
│   ├── spec.md                  # 本文件（需求正本）
│   ├── architecture.md          # 选型对比（含立项三问）、模块划分、数据流
│   ├── adr/                     # 决策记录：为什么选它/放弃了什么/代价是什么
│   └── acceptance.md            # 逐条验收自查报告
├── api-gateway/  chat-service/  rag-service/  ingest-worker/  mcp-server/
├── web/                         # op.gg 风格页面 + 助手弹窗
└── deploy/                      # docker-compose（Nacos/Redis/RabbitMQ/Prometheus/Tempo/Grafana）
```

## 6. 开发流程（按 spec-driven-project.md 步骤 2-6）

1. 架构设计 → `docs/architecture.md`（选型对比 + 立项三问 + 数据流）。
2. 任务规划 → 内部任务清单（不写回路线图仓库）。
3. 一次性实现完整项目（稳定、符合架构、2.0.1 GA API、开箱优先）。
4. 验收：逐条自查写入 `docs/acceptance.md`，未通过项当场修复或明示缺口。
5. 归档：目录改名 `summoner-assistant` → GitHub 建同名仓库 push → `repo_url` 写回 roadmap 仓库 `.trae/study_mode.json`（status=completed）。

## 7. 边界（硬性约束，继承 spec-driven-project.md）

- 只做项目本身：不生成知识点任务/教程、不做飞书窗口操作、不推进 Phase。
- 不动路线图仓库其他内容（仅 study_mode.json 状态写回）。
- spec-brief.md 只读；歧义向用户澄清，禁止臆断补齐。
