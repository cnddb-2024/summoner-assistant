# ADR 002：短期记忆 = 自研 Redis 仓储（官方 SPI 薄层）+ 官方窗口内核

日期：2026-12-05 · 状态：已采纳

## 背景

spec 硬性要求多轮会话记忆（Redis 方案，对齐前置教程体系）。

## 决策

自研 `RedisChatMemoryRepository implements ChatMemoryRepository`（约 50 行），窗口淘汰交给官方 `MessageWindowChatMemory`（maxMessages=20），挂载用官方 `MessageChatMemoryAdvisor`（包名 `org.springframework.ai.chat.client.advisor`，jar tf 实证——不在 chat.memory 包）。

## 立项三问

- **当前版本有什么**：ChatMemory SPI（MessageWindowChatMemory + ChatMemoryRepository）；开箱仓储 starter 仅 JDBC（本地 m2 构件清单实证），无 Redis。
- **更高 GA 版本有什么**：2.1 改名 Session Memory，无新增 Redis 仓储 GA。
- **为什么不用 JDBC**：本仓库记忆/画像/限流/向量库基建统一在 Redis，为短期记忆单引 PostgreSQL 违背运维面最小化。

## 后果

- 正面：基建零新增；消息序列化形态自主可控（只存 USER/ASSISTANT）。
- 负面：自担消息 JSON 序列化与存储责任；官方升级仓储能力时需自行跟进。
- 坑点备忘：SYSTEM 提示词每请求动态组装（领域人设+画像），不入库；saveAll 语义为整体替换（先 DELETE 再 RPUSH）。
