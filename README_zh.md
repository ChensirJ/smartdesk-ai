# SmartDesk AI

[English](./README.md) | [简体中文](./README_zh.md)

SmartDesk AI 是一个基于 Spring Boot 3 的企业内部知识库问答与工单助手后端项目，整合了多模型网关、异步 RAG 知识库流水线、Agent 工具调用以及内置 Web 控制台。

## 界面预览

### 智能助手（SSE 流式对话、RAG 引用溯源与 Agent 工具调用）
![智能助手](./docs/images/chat.png)

### 知识库管理（异步切片入库与索引状态）
![知识库管理](./docs/images/knowledge.png)

### 企业工单中心
![企业工单中心](./docs/images/tickets.png)

### AI 网关监控与调用审计
![AI 网关监控](./docs/images/metrics.png)

## 主要功能

- **多模型网关与安全治理**
  - 通过统一的 `LlmProvider` 抽象同时支持本地 Ollama 与 OpenAI 兼容协议接口（通义千问、DeepSeek、OpenAI 等）。
  - 支持按策略路由，云端模型连续超时或报错时触发熔断并自动降级至本地模型。
  - 支持敏感词检测强制走本地隐私路由、敏感信息前置脱敏，以及 3 层提示词注入防护（输入守卫拦截、`<knowledge_context>` 上下文隔离降权、工具最小权限与写频控）。
  - 内置热点问答 Redis 缓存（`SemanticCacheService`），重复高频问题毫秒级 0 Token 返回并统计缓存命中率。
- **限流、反馈闭环与可观测性**
  - 基于 Redis + Lua 脚本实现按用户的原子 QPS 限流，并配合每日 Token 额度统计。
  - 全链路透传 `X-Trace-Id`（写入 SLF4J MDC），在 MySQL 记录调用审计日志（`ai_audit_log`）及回答点赞/点踩 Bad Case（`chat_feedback`），同时通过 `/actuator/prometheus` 暴露标准 Prometheus 指标。
- **异步 RAG 知识库**
  - 支持 PDF（魔数校验 + 200 页安全上限）、Markdown、TXT 文档上传，基于 SHA-256 做幂等去重。
  - 通过 RabbitMQ（手动 ACK + 死信队列 DLQ）异步完成文档解析、重叠切片、向量化与双写存储。
  - 支持多轮对话 Query Rewrite（查询改写）与按部门权限隔离的混合检索（Qdrant 语义向量 + MySQL `ngram` 全文 + RRF 融合），返回页码级引用溯源。
- **Agent 工具调用、长会话记忆与 RBAC**
  - 内置工单查询（`query_ticket`，含归属校验）、自动建单（`create_ticket`，含枚举白名单）和知识库检索（`search_knowledge_base`）工具。
  - 基于 Java 21 虚拟线程实现 SSE 流式输出，会话上下文采用 Redis 滑动窗口 + MySQL 持久化 + 超长会话自动摘要压缩。
  - 内置轻量 HMAC-SHA256 JWT 鉴权与 RBAC（演示账号：`admin/admin123`、`dev/dev123`、`finance/finance123`），前端 Markdown 输出经 DOMPurify 净化防 XSS。

## 系统架构

```mermaid
flowchart TB
    Client["Web 控制台 / API 客户端"] --> Filter["TraceIdFilter"]
    Filter --> API["Spring Boot 3 (Java 21 SSE)"]

    API --> RateLimit["Redis + Lua 限流"]
    RateLimit --> Mask["数据脱敏 & 隐私路由守卫"]
    Mask --> Orch["AgentOrchestrator"]

    Orch --> Tools["Agent 工具集 (工单 / 知识库)"]
    Orch --> RAG["混合检索 (Qdrant + MySQL 全文 + RRF)"]
    Orch --> Gateway["LlmGatewayService (路由与熔断降级)"]

    Gateway --> Ollama["Ollama (本地推理与向量化)"]
    Gateway -.-> Cloud["云端 OpenAI 兼容接口"]

    Upload["文档上传"] --> MQ["RabbitMQ (异步队列 + 死信队列)"]
    MQ --> Worker["文档解析 + 切片 + 向量化"]
    Worker --> Qdrant["Qdrant"]
    Worker --> MySQL["MySQL 8"]
```

## 技术栈

- **后端**：Java 21、Spring Boot 3.4、MyBatis-Plus、WebFlux `WebClient`、Apache PDFBox、Knife4j（OpenAPI 3）
- **存储与中间件**：MySQL 8、Redis 7、RabbitMQ 3.13、Qdrant
- **模型接入**：Ollama（默认）及任意 OpenAI 兼容云端 API
- **前端**：Vue 3 + Element Plus（由 Spring Boot 静态托管于 `src/main/resources/static`，无需额外构建）

## 目录结构

```text
.
├── docker-compose.yml              # MySQL、Redis、RabbitMQ、Qdrant 编排
├── docker/mysql/init.sql           # 表结构与演示工单数据
├── sample-docs/                    # 用于测试 RAG 的示例文档
├── pom.xml
└── src/main/
    ├── java/com/smartdesk/ai/
    │   ├── agent/                  # 任务编排器与 Function Calling 工具
    │   ├── common/                 # 统一返回、TraceId、脱敏、全局异常处理
    │   ├── config/                 # 配置属性、RabbitMQ、WebClient、MyBatis-Plus
    │   ├── controller/             # 对话 SSE、知识库、工单、监控接口
    │   ├── dto/                    # 请求与响应对象
    │   ├── entity/ & mapper/       # MyBatis-Plus 实体与 Mapper
    │   ├── llm/                    # 多模型适配器、网关路由与熔断降级
    │   ├── rag/                    # 解析、切片、Qdrant 客户端、MQ 消费者
    │   └── service/                # 限流、会话记忆、工单、指标统计
    └── resources/
        ├── application.yml
        ├── lua/rate_limit.lua
        └── static/                 # 内置 Web 控制台
```

## 快速开始

### 环境要求

- Java 21+、Maven 3.9+（或 IntelliJ IDEA）
- Docker / Docker Compose
- 本地已运行 [Ollama](https://ollama.com/) 并拉取对话模型（默认配置为 `qwen3.5:4b`，可自行修改）

### 1. 启动依赖中间件

```bash
docker compose up -d
```

启动后将开放 MySQL（`3306`）、Redis（`6379`）、RabbitMQ（`5672` / 管理台 `15672`）和 Qdrant（`6333`），并自动执行 `docker/mysql/init.sql` 初始化库表与预置工单。

### 2. 模型配置（可选）

默认仅使用本地 Ollama（`http://localhost:11434`）。如需切换模型或启用云端主用 + 本地降级，可在 `src/main/resources/application.yml` 或通过环境变量配置：

| 环境变量 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `AI_DEFAULT_ROUTE` | `local` | 默认路由策略：`local` 或 `cloud` |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | 本地 Ollama 服务地址 |
| `OLLAMA_CHAT_MODEL` | `qwen3.5:4b` | 本地对话模型名称 |
| `OLLAMA_EMBED_MODEL` | `qwen3.5:4b` | 向量化模型（如 `nomic-embed-text`、`bge-m3`） |
| `CLOUD_AI_ENABLED` | `false` | 是否启用云端 OpenAI 兼容模型 |
| `CLOUD_AI_BASE_URL` | `https://dashscope.aliyuncs.com/compatible-mode/v1` | 云端 API 地址 |
| `CLOUD_AI_API_KEY` | *(空)* | 云端 API Key |
| `CLOUD_AI_MODEL` | `qwen-plus` | 云端对话模型名称 |

### 3. 启动后端服务

```bash
mvn spring-boot:run
```

或在 IntelliJ IDEA 中直接运行 `com.smartdesk.ai.SmartDeskAiApplication`。

### 4. 访问地址

- **Web 控制台**：`http://localhost:8080`
- **接口文档（Knife4j）**：`http://localhost:8080/doc.html`
- **Prometheus 指标**：`http://localhost:8080/actuator/prometheus`
- **RabbitMQ 管理台**：`http://localhost:15672`（账号/密码：`guest` / `guest`）
- **Qdrant 控制台**：`http://localhost:6333/dashboard`

## 主要接口

| 方法 | 路径 | 说明 |
| :--- | :--- | :--- |
| `POST` | `/api/auth/login` | 演示账号登录获取 JWT（`admin` / `dev` / `finance`） |
| `POST` | `/api/chat/stream` | SSE 流式对话（支持 `AUTO` / `RAG` / `AGENT` / `DIRECT` 模式） |
| `GET` | `/api/chat/sessions` | 获取用户历史会话列表 |
| `POST` | `/api/feedback` | 提交回答有用/无用反馈（Bad Case 收集） |
| `POST` | `/api/knowledge/upload` | 上传 PDF / MD / TXT 文档并触发异步解析入库 |
| `GET` | `/api/knowledge/documents` | 查询文档列表及解析状态 |
| `GET` | `/api/knowledge/documents/{docId}/chunks` | 查看指定文档的全部索引切片 |
| `GET` | `/api/knowledge/search` | 按部门权限隔离的混合检索测试（Qdrant 向量 + MySQL 全文） |
| `GET` | `/api/tickets` | 查询工单列表 |
| `POST` | `/api/tickets` | 创建工单 |
| `GET` | `/api/metrics/overview` | 获取网关监控指标、缓存命中率、审计日志与 Bad Case 列表 |

## 单元测试与性能测试

### 单元测试与并发基准测试（JUnit 5）

共 28 项测试，覆盖多模型路由与熔断降级、Redis+Lua 双维度限流、热点问答缓存、RAG RRF 混合检索与部门隔离、多轮 Query Rewrite、长会话摘要压缩、3 层提示词注入防护、JWT/RBAC、Prometheus 指标以及 Java 21 虚拟线程并发压测：

```bash
mvn test
```

### 在线 HTTP 接口压测

后端启动于 `http://localhost:8080` 后，可直接运行项目自带的 Python 3 压测脚本（仅依赖标准库，无需安装第三方包）：

```bash
python3 scripts/perf_test.py --base-url http://localhost:8080
# 附加测试 /api/chat/stream 的突发 QPS 限流保护
python3 scripts/perf_test.py --base-url http://localhost:8080 --with-ratelimit
```

### 基准测试结果

**测试环境**
- 硬件配置：Apple MacBook Air（M5，16GB 统一内存，512GB SSD）
- 运行环境：Java 21、Spring Boot 3.4.3、Ollama（`qwen3.5:4b`）
- 依赖中间件：同机 Docker Compose 部署（MySQL 8 `innodb-buffer-pool-size=128M`、Redis 7 `maxmemory=128M`、RabbitMQ 3.13、Qdrant v1.12.5）

**JUnit 5 并发基准测试（Java 21 虚拟线程）**

| 测试项 | 并发请求数 | 总耗时 | 吞吐量 | P50 | P99 |
| :--- | :---: | :---: | :---: | :---: | :---: |
| `DesensitizeUtil.mask`（敏感信息脱敏） | 10,000 | 186 ms | 53,763 ops/s | 50 µs | 1.2 ms |
| `LlmGatewayService`（并发路由与熔断降级） | 500 | 48 ms | 10,417 ops/s | 553 µs | 17.1 ms |
| `TextChunkerService.chunk`（~50KB 文档切片） | 100 | 30 ms | 3,333 ops/s | 845 µs | 12.7 ms |

**HTTP 接口压测结果（`scripts/perf_test.py`）**

| 接口 | 总请求数 | 并发数 | 成功数 | QPS | 平均耗时 | P50 | P95 | P99 |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| `GET /api/knowledge/documents` | 100 | 20 | 100/100 | 2,123.7 | 8.5 ms | 8.3 ms | 12.4 ms | 14.7 ms |
| `GET /api/tickets` | 200 | 20 | 200/200 | 1,512.8 | 12.6 ms | 9.0 ms | 44.7 ms | 49.9 ms |
| `GET /api/metrics/overview` | 100 | 20 | 100/100 | 1,107.5 | 16.7 ms | 15.9 ms | 28.0 ms | 34.8 ms |
| `GET /api/knowledge/search` | 40 | 8 | 40/40 | 9.4 | 849.7 ms | 15.5 ms | 4,183.2 ms | 4,183.8 ms |

- **突发限流验证（`qps-per-user=5`，12 并发请求 `/api/chat/stream`）**：成功拦截 `7/12` 次超额请求，Redis + Lua 原子限流按预期生效。
- 关于 `/api/knowledge/search` 长尾延迟说明：P50 为 `15.5 ms`，P95/P99 偏高是因为当前仅部署了纯对话模型 `qwen3.5:4b`，检索时每次会先探测 Ollama `/api/embed` 再降级到本地哈希向量；配置专用向量模型（如 `nomic-embed-text`）后可消除探测开销。

## 开源协议

MIT
