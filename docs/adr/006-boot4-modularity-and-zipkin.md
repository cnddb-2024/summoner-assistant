# ADR 006：Boot 4 模块化适配 + 链路追踪选 Zipkin

日期：2026-12-05 · 状态：已采纳

## 决策 1：Boot 4 模块化依赖适配（jar 实证）

Boot 4 拆分后三个必须知道的差异（本项目全部踩过并修复）：

1. **starter-web 不含 restclient**：`spring-boot-starter-web` 4.1.1 的 pom 只带 jackson/tomcat/http-converter/webmvc（jar pom 实证）。需要 `RestClient.Builder` 自动配置的服务（mcp-server、ingest-worker）显式加 `spring-boot-starter-restclient`。
2. **Jackson 3**：坐标 `tools.jackson`（JsonMapper/JsonNode），Jackson 2 的 `com.fasterxml.jackson.databind` 不在编译 classpath（demo T5 实证）。
3. **追踪 starter**：`spring-boot-starter-zipkin` 替代旧 tracing 三件套；生效键名 `management.tracing.export.zipkin.endpoint`（旧 `management.zipkin.tracing.*` 已 error 级废弃，A8 jar 实证）。

## 决策 2：链路追踪用 Zipkin，不用 Tempo

- **当前版本有什么**：Boot 4 原生 zipkin starter（Brave tracer），A8 2026-12-04 E2E 实证路径。
- **为什么不用 Tempo**：Tempo 走 OTLP 管线（micrometer-registry-otlp + otlp 端点配置），收益在大规模 trace 存储与 Grafana 关联——学习项目规模用不上。
- **代价**：Grafana 内 trace 关联弱于 Tempo 栈；Zipkin 单体存储不适合大规模（明确不追求）。

## 冒烟证据

Zipkin API 实查 rag-service trace：`http get /api/rag/search → embedding → redis query`，跨服务（gateway→chat→mcp→rag）traceparent 串联正常（2026-12-05）。

## 附：MCP 与网络访问坑位

- `@McpTool` 包名 2.0.1 = `org.springframework.ai.mcp.annotation`（1.1 教程的 `org.springframework.ai.tool.annotation` 是本地 @Tool，另一回事）。
- MCP client 惰性握手：`initialized=false` 时启动不依赖 mcp-server 存活，首个请求才 tools/list——注册表启动期只存工具名，每请求解析回调。
- 代理环境直连 Riot API：Invoke-WebRequest 默认栈对代理 TLS 握手可能失败（PS5 TLS1.2 需显式开启），Java 服务走 JVM 网络栈不受影响。
