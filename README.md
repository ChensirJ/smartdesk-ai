# SmartDesk AI · 企业级智能知识库与 Agent 协同平台

> **技术定位**：基于 **Java 21 + Spring Boot 3.4 + MyBatis-Plus + MySQL 8 + Redis 7 + RabbitMQ + Qdrant + Ollama (`qwen3.5:4b`)** 构建的企业级 AI 后端工程项目。  
> **硬件适配**：专为 **MacBook Air M5（16GB 统一内存）+ 本地 Ollama `qwen3.5:4b`** 深度轻量化设计，全套中间件仅占用 **~750MB** 内存，开箱即用。

---

## 一、系统架构图

```mermaid
flowchart TB
    UI["Web 控制台 (SSE 流式对话 / 知识库 / 工单 / 监控)"] --> Filter["TraceIdFilter 全链路追踪"]
    Filter --> Ctrl["Spring Boot 3 (Java 21 虚拟线程 SSE)"]

    subgraph Gateway["AI 多模型网关与治理"]
        Rate["Redis + Lua 双维度限流 (QPS + 每日Token)"]
        Mask["数据脱敏 & 隐私路由守卫"]
        Router["LlmGatewayService (策略路由 + 熔断降级)"]
        Ollama["本地 Ollama (qwen3.5:4b 隐私/兜底)"]
        Cloud["云端 OpenAI 兼容协议 (通义千问/DeepSeek)"]
        Router --> Ollama
        Router -.-> Cloud
    end

    subgraph RAG["异步化 RAG 知识库引擎"]
        Upload["文档上传 (SHA-256 幂等去重)"] --> MQ["RabbitMQ 异步队列 + 死信队列 DLQ"]
        MQ --> Consumer["PDFBox/MD 解析 + 滑动窗口切片 + Ollama 向量化"]
        Consumer --> Qdrant["Qdrant 语义向量库"]
        Consumer --> MySQLChunk["MySQL ngram 全文索引"]
        Qdrant --> RRF["Hybrid Search + RRF 融合排序 + 引用溯源"]
        MySQLChunk --> RRF
    end

    subgraph Agent["Agent 智能体与 Function Calling"]
        Orch["AgentOrchestrator 任务编排"] --> Tools["AgentToolRegistry"]
        Tools --> T1["query_ticket (查工单)"]
        Tools --> T2["create_ticket (自动建单)"]
        Tools --> T3["search_knowledge_base (查知识库)"]
    end

    Ctrl --> Rate --> Mask --> Orch
    Orch --> RRF
    Orch --> Router
    Ctrl --> RedisMem["Redis 会话滑动窗口缓存"]
    Ctrl --> MySQL["MySQL 8 (会话/工单/审计日志)"]
```

---

## 二、核心工程亮点（直接对应 Java AI 后端高频面试点）

1. **多模型 AI 网关 + 自动熔断降级**：
   - 统一 `LlmProvider` 策略接口，同时支持本地 **Ollama (`qwen3.5:4b`)** 和任意 **OpenAI 兼容云端模型**（通义千问/DeepSeek/OpenAI）。
   - 支持 **隐私关键词自动路由本地**（如包含“薪资/机密/密码”强制走本地 Ollama，数据不出内网）以及 **云端连续失败熔断自动切本地兜底**。
2. **双维度限流 + 前置脱敏 + 全链路可观测**：
   - 基于 **Redis + Lua 脚本** 实现原子级用户 QPS 限流，并叠加每日 Token 额度管控。
   - 前置正则脱敏手机号、身份证号、邮箱、银行卡号；`TraceIdFilter` 透传 `X-Trace-Id`；实时记录 **TTFT 首字延迟、总耗时、Token 消耗与降级率**。
3. **RabbitMQ 异步解耦的 RAG 知识库引擎（含引用溯源）**：
   - 文档上传采用 **SHA-256 幂等去重**，通过 **RabbitMQ（手动 ACK + 死信队列 DLQ）** 异步完成 PDFBox 按页解析、段落+滑动窗口重叠切片与向量入库。
   - 检索层采用 **Qdrant 语义向量 + MySQL ngram 全文检索 + RRF 倒数排名融合**，回答自带 `[1][2]` **页码级引用溯源**。
4. **Agent Function Calling 真实业务闭环**：
   - 注册 `query_ticket`、`create_ticket`、`search_knowledge_base` 工具，支持通过自然语言直接查询/创建 MySQL 工单并实时可视化展示工具调用轨迹。
5. **Java 21 虚拟线程 SSE 流式输出**：
   - 使用 `Executors.newVirtualThreadPerTaskExecutor()` 支撑高并发 SSE 长连接流式推流，极大降低线程内存开销。

---

## 三、MacBook Air M5 (16G) 快速启动指南

### 1. 确认本地 Ollama 已运行
```bash
ollama list
# 确认列表中包含 qwen3.5:4b（如需更快向量化，可选执行：ollama pull nomic-embed-text）
```

### 2. 一键拉起轻量化中间件（MySQL + Redis + RabbitMQ + Qdrant）
```bash
docker compose up -d
```
> 中间件总内存占用约 **750MB**（MySQL 已配置 `innodb-buffer-pool-size=128M`，Redis 限制 `128MB`）。

### 3. 启动 Spring Boot 后端（推荐用 IntelliJ IDEA 直接运行 `SmartDeskAiApplication`）
或使用命令行：
```bash
mvn spring-boot:run -Dspring-boot.run.jvmArguments="-Xmx512m"
```

### 4. 访问体验
- **Web 控制台**：打开浏览器访问 `http://localhost:8080`
- **Knife4j 接口文档**：`http://localhost:8080/doc.html`
- **RabbitMQ 管理台**：`http://localhost:15672`（账号/密码：`guest` / `guest`）
- **Qdrant 向量库控制台**：`http://localhost:6333/dashboard`

### 5. 推荐演示顺序（3 分钟跑完所有亮点）
1. 进入 **RAG 知识库** -> 上传项目自带的 `sample-docs/company-it-handbook.md`，观察状态从 `PENDING -> PROCESSING -> COMPLETED`。
2. 切回 **智能对话** -> 点击快捷词 **“查报销标准 (RAG)”**，查看流式回答与 `[1]` 页码引用溯源。
3. 点击 **“查工单进度 (Agent)”** 和 **“自动建工单 (Agent)”**，再到 **企业工单中心** 确认 MySQL 已实时写入新工单。
4. 点击 **“脱敏+隐私本地路由”**，再到 **AI 网关监控** 查看 `LOCAL_PRIVACY_GUARD` 路由策略、TTFT 首字延迟与 TraceId 审计日志。

---

## 四、可选：开启云端主用 + 本地 4B 自动降级
只需通过环境变量注入任意兼容 OpenAI 协议的 API Key（例如阿里云百炼通义千问或 DeepSeek）：
```bash
export AI_DEFAULT_ROUTE=cloud
export CLOUD_AI_ENABLED=true
export CLOUD_AI_API_KEY=sk-xxxx
export CLOUD_AI_MODEL=qwen-plus
```
当故意配置错误 Key 或断网时，可实时演示云端报错后自动熔断降级至本地 `qwen3.5:4b` 兜底。
