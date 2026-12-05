# ADR 004：RAG 采用 Agentic RAG（Tool Calling Loop），不用固定管道

日期：2026-12-05 · 状态：已采纳（用户定案，spec 4.2.1）

## 背景

固定管道（QuestionAnswerAdvisor）= 提问即检索、原句直查、单轮。spec 定案升级为 Agentic RAG。

## 决策

检索动作 = MCP 工具 `search_knowledge_base`（mcp-server 发布，内部 OpenFeign 调 rag-service）。英雄攻略 Agent 挂载该工具后由框架 Tool Calling Loop 自动驱动：模型自主决策**是否检索 → 改写查询 → 多轮补充检索（上限 2 次，提示词约束）→ 评估充分性 → 带引用作答**。

## 选型对比

| 维度 | 固定管道 | Agentic RAG（本项目） |
|---|---|---|
| 检索时机 | 每问必检（代码写死） | 模型按需决策，可跳过 |
| 查询处理 | 用户原句直查 | 改写/消解指代/拆解复合问题 |
| 检索轮次 | 固定单轮 | 多轮多跳（受工具上限约束） |
| 延迟/成本 | 低（1 次 LLM 调用） | 高（多轮 LLM 决策） |
| 复杂问题 | 检索不足难补救 | 可补检自纠 |
| 典型失败 | "刚才那个英雄"指代必失败 | 决策错误可能漏检索 |

## 为什么

客服场景多轮对话占比高，指代消解是刚需；固定管道在"原句含指代"时检索必失败且无自纠路径。

## 代价（必须口述）

① 每轮检索前多一次 LLM 决策（延迟 + token）；② 模型可能"该查不查"——三层兜底：工具 description 写清调用时机 + Agent system prompt 边界 + Tool Call 上限（40/150 jar 实证）；③ 空库/检索服务不可用时依赖"未找到证据"结构化信号收敛（A10 质量信号纪律）。

## 冒烟证据

Zipkin trace：`http get /api/rag/search → embedding(Ollama) → redis query(RediSearch KNN)`（2026-12-05 实测）；空库时回答收敛并声明知识库无内容。
