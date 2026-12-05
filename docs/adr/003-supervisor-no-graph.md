# ADR 003：Supervisor = 纯 Spring AI 一跳路由，不引 Spring AI Alibaba Graph

日期：2026-12-05 · 状态：已采纳

## 背景

参照项目 springai2-demo A3 用 spring-ai-alibaba-graph（StateGraph/CompiledGraph/条件边）实现多 Agent。本项目 spec 定 Supervisor 模式 + 4 领域 Agent。

## 决策

意图分类用 `entity(RouteDecision)` 结构化输出直接产出路由决策 + 指代消解文本；领域 Agent 为独立 ChatClient（专属 system prompt + MCP 工具子集）。委派一跳完成，不做 supervisor-worker 多轮循环。

## 立项三问

- **当前版本有什么**：entity() 结构化输出 + .tools() 工具挂载足以实现路由委派。
- **参照系有什么**：graph 提供状态管理、条件边、重环防护（supervisorRounds）、并行分支。
- **为什么不用 graph**：本项目路由拓扑是"一跳分类 + 单 Agent 作答"（与 banking-assistant Agent Router 同构），无多轮协作需求；引 1.x 线独立生态换用不上的能力是负资产。

## 后果

- 正面：依赖面最小（纯 2.0.1 GA）、意图路由可单测、面试口径清晰（workflow routing vs agent loop 的边界）。
- 负面：无图编排的状态/重环能力；若演进为多轮协作需补轮次闸门——本项目以 Tool Call 上限（默认 40/150，tools.md jar 实证）兜底单 Agent 循环。
