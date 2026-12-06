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

- **Multi-Model LLM Gateway**
  - Unified `LlmProvider` abstraction supporting local Ollama models and OpenAI-compatible APIs (OpenAI, Qwen/DashScope, DeepSeek, etc.).
  - Configurable routing with circuit-breaker fallback to a local model when upstream cloud APIs fail or time out.
  - Sensitive-keyword detection to keep private queries on the local model, plus regex-based masking for phone numbers, IDs, emails, and bank cards.
- **Rate Limiting & Observability**
  - Per-user QPS limiting via Redis + Lua script and daily token quota tracking.
  - Request `TraceId` propagation (`X-Trace-Id` / MDC) and audit logging in MySQL (`ai_audit_log`) capturing TTFT, total latency, token usage, and fallback events.
- **Asynchronous RAG Pipeline**
  - Supports PDF, Markdown, and plain text uploads with SHA-256 deduplication.
  - Decouples parsing, chunking, embedding, and indexing through RabbitMQ (manual ACK + DLQ).
  - Hybrid retrieval combining Qdrant vector search and MySQL `ngram` full-text search with Reciprocal Rank Fusion (RRF), returning page-level citations.
- **Agent Tool Calling**
  - Built-in tools for querying tickets (`query_ticket`), creating tickets (`create_ticket`), and searching the knowledge base (`search_knowledge_base`).
  - Streaming responses over Server-Sent Events (SSE) backed by Java 21 virtual threads, with Redis sliding-window session memory and MySQL persistence.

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
- **RabbitMQ Management**: `http://localhost:15672` (`guest` / `guest`)
- **Qdrant Dashboard**: `http://localhost:6333/dashboard`

## Core API Endpoints

| Method | Path | Description |
| :--- | :--- | :--- |
| `POST` | `/api/chat/stream` | SSE streaming chat (supports `AUTO`, `RAG`, `AGENT`, `DIRECT`) |
| `GET` | `/api/chat/sessions` | List user chat sessions |
| `POST` | `/api/knowledge/upload` | Upload PDF/MD/TXT document for async indexing |
| `GET` | `/api/knowledge/documents` | List documents and ingestion status |
| `GET` | `/api/knowledge/search` | Test hybrid search (Qdrant + MySQL full-text) |
| `GET` | `/api/tickets` | List support tickets |
| `POST` | `/api/tickets` | Create a support ticket |
| `GET` | `/api/metrics/overview` | Gateway metrics (TTFT, latency, tokens, fallback rate, audit logs) |

## Testing & Performance Benchmark

### Unit Tests & Concurrency Benchmarks (JUnit 5)

Run all unit tests (gateway routing/fallback, Redis+Lua rate limiting, RAG RRF fusion, multi-turn agent orchestration) and Java 21 virtual-thread concurrency benchmarks:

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

## License

MIT
