# ADR 001：Spring AI 版本基线锁定 2.0.1 GA

日期：2026-12-05 · 状态：已采纳

## 背景

项目要求版本基线 Spring AI 2.0.1 GA（spec 硬性约束），所有框架代码基于该版本 API 编写。

## 决策

- 父 pom `spring-ai-bom 2.0.1`，全部 spring-ai-starter-* 不写版本号（BOM 管理）。
- API 断言走三级验证链：本地镜像（springai2-demo docs/springai-official）→ 官网 → jar 实证，冲突以 jar 为准。

## 立项三问

- **当前版本有什么**：ChatClient/Advisor 体系、Tool Calling Loop 自动驱动、entity() 结构化输出、MCP server/client starter（STREAMABLE 默认）、gen_ai 观测指标。
- **更高 GA 版本有什么**：2.0.2/2.0.3 为补丁版（语义缓存收紧、缓存 token 计入 promptTokens）；2.1 无 GA（M 里程碑不算，且 ChatMemory 将改名 Session Memory）。
- **为什么不用更高版本**：与 springai2-demo 学习主线同基线，学习成果直接迁移；2.0.2/2.0.3 差异不影响本项目用到的能力；2.1 未 GA。

## 后果

- 正面：API 写法与既有 jar 实证知识完全对齐，坑点可复用。
- 负面：错过 2.1 的结构化输出增强；ChatMemory→Session Memory 迁移风险留待升级时处理（3.0 全家 deprecated 提示在案）。
