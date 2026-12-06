# SmartDesk AI

[English](./README.md) | [简体中文](./README_zh.md)

SmartDesk AI is a Java backend service for internal knowledge base Q&A and IT/support ticket automation. Built with Spring Boot 3, it combines a multi-model LLM gateway, an asynchronous RAG pipeline, and function-calling agents, with a lightweight web console included.

## Screenshots

### Chat Workbench (SSE Streaming, RAG Citations & Agent Tool Calling)
![Chat Workbench](./docs/images/chat.png)

### Knowledge Base Management (Async Ingestion & Chunk Indexing)
![Knowledge Base](./docs/images/knowledge.png)

### Ticket Center
![Ticket Center](./docs/images/tickets.png)

### AI Gateway Metrics & Audit Logs
![Gateway Metrics](./docs/images/metrics.png)

## Features

- **Multi-Model LLM Gateway & Guardrails**
  - Unified `LlmProvider` abstraction supporting local Ollama models and OpenAI-compatible APIs (OpenAI, Qwen/DashScope, DeepSeek, etc.).
  - Configurable routing with circuit-breaker fallback to a local model when upstream cloud APIs fail or time out.
  - Sensitive-keyword detection to keep private queries on the local model, regex-based PII masking, and 3-layer prompt injection defense (input guard, `<knowledge_context>` delimiter isolation, and tool least-privilege/write-call throttling).
  - Hot Q&A Redis cache (`SemanticCacheService`) for repeat questions with zero-token fast responses and cache hit rate tracking.
- **Rate Limiting, Feedback & Observability**
  - Per-user QPS limiting via Redis + Lua script and daily token quota tracking.
  - Request `TraceId` propagation (`X-Trace-Id` / MDC), MySQL audit logs (`ai_audit_log`), answer up/down feedback (`chat_feedback` Bad Case collection), and Prometheus metrics exposed at `/actuator/prometheus`.
- **Asynchronous RAG Pipeline**
  - Supports PDF (magic-byte validated, 200-page cap), Markdown, and plain text uploads with SHA-256 deduplication.
  - Decouples parsing, chunking, embedding, and indexing through RabbitMQ (manual ACK + DLQ).
  - Multi-turn query rewriting (`QueryRewriteService`) and department-scoped hybrid retrieval combining Qdrant vector search and MySQL `ngram` full-text search with RRF fusion and page-level citations.
- **Agent Tool Calling, Memory & RBAC**
  - Built-in tools for querying tickets (`query_ticket` with owner check), creating tickets (`create_ticket` with enum whitelist), and searching the knowledge base (`search_knowledge_base`).
  - SSE streaming backed by Java 21 virtual threads, Redis sliding-window memory with MySQL persistence, and automatic rolling summary compression for long sessions.
  - Lightweight HMAC-SHA256 JWT authentication and RBAC (`ADMIN` / `USER`, department isolation) with built-in demo accounts (`admin/admin123`, `dev/dev123`, `finance/finance123`).
  - Frontend Markdown output sanitized via DOMPurify against XSS.

## Architecture

```mermaid
flowchart TB
    Client["Web UI / API Client"] --> Filter["TraceIdFilter"]
    Filter --> API["Spring Boot 3 (Java 21 SSE)"]

    API --> RateLimit["Redis + Lua Rate Limiter"]
    RateLimit --> Mask["Desensitize & Privacy Guard"]
    Mask --> Orch["AgentOrchestrator"]

    Orch --> Tools["Agent Tools (Tickets / KB)"]
    Orch --> RAG["Hybrid Search (Qdrant + MySQL Fulltext + RRF)"]
    Orch --> Gateway["LlmGatewayService (Routing & Fallback)"]

    Gateway --> Ollama["Ollama (Local LLM & Embeddings)"]
    Gateway -.-> Cloud["OpenAI-Compatible Cloud API"]

    Upload["Document Upload"] --> MQ["RabbitMQ (Ingest Queue + DLQ)"]
    MQ --> Worker["Parser + Chunker + Embedder"]
    Worker --> Qdrant["Qdrant"]
    Worker --> MySQL["MySQL 8"]
```

## Tech Stack

- **Backend**: Java 21, Spring Boot 3.4, MyBatis-Plus, WebFlux `WebClient`, Apache PDFBox, Knife4j (OpenAPI 3)
- **Storage & Middleware**: MySQL 8, Redis 7, RabbitMQ 3.13, Qdrant
- **LLM Runtime**: Ollama (default) and/or any OpenAI-compatible endpoint
- **Frontend**: Vue 3 + Element Plus served directly by Spring Boot (`src/main/resources/static`)

## Project Structure

```text
.
├── docker-compose.yml              # MySQL, Redis, RabbitMQ, Qdrant
├── docker/mysql/init.sql           # Schema and seed ticket data
├── sample-docs/                    # Sample markdown doc for testing RAG
├── pom.xml
└── src/main/
    ├── java/com/smartdesk/ai/
    │   ├── agent/                  # Orchestrator and function-calling tools
    │   ├── common/                 # Response wrapper, TraceId, masking, exceptions
    │   ├── config/                 # Properties, RabbitMQ, WebClient, MyBatis-Plus
    │   ├── controller/             # Chat SSE, Knowledge, Ticket, Metrics APIs
    │   ├── dto/                    # Request/response models
    │   ├── entity/ & mapper/       # MyBatis-Plus entities and mappers
    │   ├── llm/                    # Provider adapters, router, circuit breaker
    │   ├── rag/                    # Parser, chunker, Qdrant client, MQ consumer
    │   └── service/                # Rate limit, chat memory, tickets, metrics
    └── resources/
        ├── application.yml
        ├── lua/rate_limit.lua
        └── static/                 # Built-in web console
```

## Getting Started

### Prerequisites

- Java 21+ and Maven 3.9+ (or IntelliJ IDEA)
- Docker / Docker Compose
- [Ollama](https://ollama.com/) running locally with a chat model pulled (default config uses `qwen3.5:4b`)

### 1. Start Infrastructure

```bash
docker compose up -d
```

This starts MySQL (`3306`), Redis (`6379`), RabbitMQ (`5672` / UI `15672`), and Qdrant (`6333`). Database tables and sample tickets are initialized automatically from `docker/mysql/init.sql`.

### 2. Configure Models (Optional)

By default, the service runs completely locally against Ollama (`http://localhost:11434`). You can override any setting in `src/main/resources/application.yml` or via environment variables:

| Environment Variable | Default | Description |
| :--- | :--- | :--- |
| `AI_DEFAULT_ROUTE` | `local` | Default route: `local` or `cloud` |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | Local Ollama endpoint |
| `OLLAMA_CHAT_MODEL` | `qwen3.5:4b` | Local chat model |
| `OLLAMA_EMBED_MODEL` | `qwen3.5:4b` | Embedding model (e.g. `nomic-embed-text`, `bge-m3`) |
| `CLOUD_AI_ENABLED` | `false` | Enable OpenAI-compatible cloud provider |
| `CLOUD_AI_BASE_URL` | `https://dashscope.aliyuncs.com/compatible-mode/v1` | Cloud API base URL |
| `CLOUD_AI_API_KEY` | *(empty)* | Cloud API key |
| `CLOUD_AI_MODEL` | `qwen-plus` | Cloud chat model |

### 3. Run the Application

```bash
mvn spring-boot:run
```

Or run `com.smartdesk.ai.SmartDeskAiApplication` directly in IntelliJ IDEA.

### 4. Access

- **Web Console**: `http://localhost:8080`
- **API Documentation (Knife4j)**: `http://localhost:8080/doc.html`
- **Prometheus Metrics**: `http://localhost:8080/actuator/prometheus`
- **RabbitMQ Management**: `http://localhost:15672` (`guest` / `guest`)
- **Qdrant Dashboard**: `http://localhost:6333/dashboard`

## Core API Endpoints

| Method | Path | Description |
| :--- | :--- | :--- |
| `POST` | `/api/auth/login` | Login with demo account to obtain JWT (`admin`/`dev`/`finance`) |
| `POST` | `/api/chat/stream` | SSE streaming chat (supports `AUTO`, `RAG`, `AGENT`, `DIRECT`) |
| `GET` | `/api/chat/sessions` | List user chat sessions |
| `POST` | `/api/feedback` | Submit answer upvote/downvote (Bad Case collection) |
| `POST` | `/api/knowledge/upload` | Upload PDF/MD/TXT document for async indexing |
| `GET` | `/api/knowledge/documents` | List documents and ingestion status |
| `GET` | `/api/knowledge/documents/{docId}/chunks` | Inspect indexed chunks of a document |
| `GET` | `/api/knowledge/search` | Test department-scoped hybrid search (Qdrant + MySQL full-text) |
| `GET` | `/api/tickets` | List support tickets |
| `POST` | `/api/tickets` | Create a support ticket |
| `GET` | `/api/metrics/overview` | Gateway metrics (TTFT, latency, cache hit rate, tokens, audit logs, Bad Cases) |

## Testing & Performance Benchmark

### Unit Tests & Concurrency Benchmarks (JUnit 5)

Run all 28 unit tests (gateway routing/fallback, Redis+Lua rate limiting, RAG RRF fusion & department isolation, multi-turn query rewrite, hot Q&A cache, long-session summary, prompt injection defense, JWT/RBAC, Prometheus counters) and Java 21 virtual-thread concurrency benchmarks:

```bash
mvn test
```

### Live HTTP Load Testing

With the application running locally on `http://localhost:8080`, run the built-in Python 3 load test script (no third-party packages required):

```bash
python3 scripts/perf_test.py --base-url http://localhost:8080
# Optionally verify QPS rate limiting on /api/chat/stream
python3 scripts/perf_test.py --base-url http://localhost:8080 --with-ratelimit
```

### Sample Benchmark Results

**Test Environment**
- Hardware: Apple MacBook Air (M5, 16GB unified memory, 512GB SSD)
- Runtime: Java 21, Spring Boot 3.4.3, Ollama (`qwen3.5:4b`)
- Infrastructure: Docker Compose on the same host (MySQL 8 with `128M` InnoDB buffer pool, Redis 7 with `128M` maxmemory, RabbitMQ 3.13, Qdrant v1.12.5)

**JUnit 5 Concurrency Benchmarks (Java 21 Virtual Threads)**

| Benchmark | Ops | Elapsed | Throughput | P50 | P99 |
| :--- | :---: | :---: | :---: | :---: | :---: |
| `DesensitizeUtil.mask` | 10,000 | 186 ms | 53,763 ops/s | 50 µs | 1.2 ms |
| `LlmGatewayService` concurrent fallback | 500 | 48 ms | 10,417 ops/s | 553 µs | 17.1 ms |
| `TextChunkerService.chunk` (~50KB doc) | 100 | 30 ms | 3,333 ops/s | 845 µs | 12.7 ms |

**HTTP Endpoint Load Test (`scripts/perf_test.py`)**

| Endpoint | Requests | Concurrency | Success | QPS | Avg | P50 | P95 | P99 |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| `GET /api/knowledge/documents` | 100 | 20 | 100/100 | 2,123.7 | 8.5 ms | 8.3 ms | 12.4 ms | 14.7 ms |
| `GET /api/tickets` | 200 | 20 | 200/200 | 1,512.8 | 12.6 ms | 9.0 ms | 44.7 ms | 49.9 ms |
| `GET /api/metrics/overview` | 100 | 20 | 100/100 | 1,107.5 | 16.7 ms | 15.9 ms | 28.0 ms | 34.8 ms |
| `GET /api/knowledge/search` | 40 | 8 | 40/40 | 9.4 | 849.7 ms | 15.5 ms | 4,183.2 ms | 4,183.8 ms |

- **Rate Limiting Burst (`qps-per-user=5`, 12 concurrent requests to `/api/chat/stream`)**: 7/12 requests rejected by the Redis + Lua limiter as expected.
- Note on `/api/knowledge/search`: P50 is `15.5 ms`; the P95/P99 tail reflects Ollama `/api/embed` probe overhead before falling back when only a chat model (`qwen3.5:4b`) is configured. Using a dedicated embedding model (e.g. `nomic-embed-text`) avoids fallback retries.

## License

MIT
