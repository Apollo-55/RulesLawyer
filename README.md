# RulesLawyer

**RulesLawyer** is a Spring Boot backend and Model Context Protocol (MCP) server for tabletop RPG rulebooks. Rulebooks can be uploaded as PDF or Markdown, parsed into structured sections and chunks, indexed in PostgreSQL (`pgvector` + `tsvector`), and queried via both a REST API and five MCP tools for AI assistants.

---

## Key Features

- **PDF & Direct Markdown Ingestion:** PDFs are extracted into structured Markdown with page markers via `OpenDataLoaderPdfExtractor`; alternatively, `.md` files or `text/markdown` payloads can be uploaded directly without PDF extraction.
- **Hybrid Search with RRF:** Combines dual-dictionary PostgreSQL full-text search (`simple` + `english` with `ILIKE` fallback) and vector similarity search (`pgvector` HNSW cosine distance) using **Reciprocal Rank Fusion (RRF)** and title/path boosting. Supports `HYBRID` (default), `KEYWORD`, and `SEMANTIC` search modes.
- **Configurable Embedding Providers (384 dimensions):** Uses a local ONNX model (`Xenova/multilingual-e5-small`) by default, and can be switched to Google Gemini (`gemini-embedding-001`), OpenAI (`text-embedding-3-small`), or `none` (keyword-only mode) — including runtime re-embedding endpoints.
- **MCP Server (Stateless WebMVC):** Exposes `list_rulebooks`, `search_rules`, `get_rulebook_toc`, `get_rulebook_section`, and `get_rule_chunk` for LLM clients.

---

## Tech Stack

| Layer | Technology |
|---|---|
| Language & Framework | Java 21, Spring Boot 4.2.0, Spring AI 2.1.0 |
| Database & Migrations | PostgreSQL 17 (`pgvector/pgvector:pg17`), `pgvector` (HNSW, `vector(384)`), `tsvector` + GIN, `pg_trgm`, Flyway |
| PDF & Markdown | `opendataloader-pdf-core` 2.5.0, Apache PDFBox 3.0.3 |
| Embeddings | Spring AI Transformers ONNX (`Xenova/multilingual-e5-small`), Google GenAI (`gemini-embedding-001`), OpenAI (`text-embedding-3-small`) |
| Interfaces | REST (`spring-boot-starter-webmvc`), MCP Server (`spring-ai-starter-mcp-server-webmvc`, `STATELESS`), Actuator |
| Testing & Containers | JUnit 5, Testcontainers (`pgvector/pgvector:pg17`), Podman / Docker |

---

## Prerequisites & Quickstart (Podman + JDK 21)

### 1. Prerequisites

- **JDK 21** (e.g. `/home/apollo/.jdks/openjdk-21.0.2`)
- **Podman** (with `podman compose`) for PostgreSQL 17 + `pgvector`

### 2. Start PostgreSQL with `pgvector`

[`compose.yaml`](compose.yaml) starts a `pgvector/pgvector:pg17` container (`ruleslawyer-postgres`) on port `5432` with database `ruleslawyer` (username/password `ruleslawyer`, configurable via `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_PORT`):

```bash
podman compose up -d
```

Verify that the health check (`pg_isready`) is healthy:

```bash
podman ps
```

### 3. Run the Application

Start RulesLawyer with JDK 21 via the Maven Wrapper (on the first startup with the default `transformers` provider, the ONNX model is cached automatically under `./data/model-cache`):

```bash
JAVA_HOME=/home/apollo/.jdks/openjdk-21.0.2 ./mvnw spring-boot:run
```

Flyway runs [`V1__init_schema.sql`](src/main/resources/db/migration/V1__init_schema.sql) automatically on startup, and extracted Markdown files are stored under `./data/markdown`. Verify the health endpoint:

```bash
curl http://localhost:8080/actuator/health
```

### 4. Import a Rulebook & Search

**PDF upload:**

```bash
curl -X POST http://localhost:8080/api/rulebooks \
  -F "file=@src/test/resources/SRD_CC_v5.2.1.pdf" \
  -F "title=D&D SRD 5.2.1" \
  -F "gameSystem=D&D 5e"
```

**Direct Markdown upload:**

```bash
curl -X POST "http://localhost:8080/api/rulebooks?title=HouseRules&gameSystem=D%26D%205e" \
  -H "Content-Type: text/markdown" \
  --data-binary @house-rules.md
```

**Run a hybrid search:**

```bash
curl "http://localhost:8080/api/rulebooks/search?query=falling+damage&mode=HYBRID"
```

---

## Switching Embedding Providers & Re-Embedding

The active provider is selected via `RULESLAWYER_EMBEDDING_PROVIDER`. Because all providers are configured to emit `384`-dimensional vectors, the PostgreSQL schema remains unchanged across switches.

### Local ONNX Model (Default)

```bash
RULESLAWYER_EMBEDDING_PROVIDER=transformers \
JAVA_HOME=/home/apollo/.jdks/openjdk-21.0.2 ./mvnw spring-boot:run
```

### Google Gemini (`gemini-embedding-001`, 384 dims)

```bash
RULESLAWYER_EMBEDDING_PROVIDER=google-genai \
GEMINI_API_KEY="your-api-key" \
JAVA_HOME=/home/apollo/.jdks/openjdk-21.0.2 ./mvnw spring-boot:run
```

### OpenAI (`text-embedding-3-small`, 384 dims)

```bash
RULESLAWYER_EMBEDDING_PROVIDER=openai \
OPENAI_API_KEY="your-api-key" \
JAVA_HOME=/home/apollo/.jdks/openjdk-21.0.2 ./mvnw spring-boot:run
```

### Embeddings Disabled (`none` – keyword search only)

```bash
RULESLAWYER_EMBEDDING_PROVIDER=none \
JAVA_HOME=/home/apollo/.jdks/openjdk-21.0.2 ./mvnw spring-boot:run
```

### Re-Embedding Existing Rulebooks After Switching Providers

After switching providers, recompute embeddings for existing rulebooks:

```bash
# Re-embed all rulebooks
curl -X POST http://localhost:8080/api/rulebooks/re-embed

# Re-embed a single rulebook
curl -X POST http://localhost:8080/api/rulebooks/1/re-embed
```

---

## Running Tests (with Podman Socket & Testcontainers)

Integration and E2E tests run against `pgvector/pgvector:pg17` via Testcontainers (see [`AbstractPostgresIntegrationTest`](src/test/java/io/github/apollo55/ruleslawyer/AbstractPostgresIntegrationTest.java)) and a deterministic test `EmbeddingModel` ([`TestEmbeddingConfig`](src/test/java/io/github/apollo55/ruleslawyer/TestEmbeddingConfig.java)).

Ensure the rootless Podman socket is active:

```bash
systemctl --user enable --now podman.socket
```

Then run the full test suite with JDK 21:

```bash
DOCKER_HOST=unix:///run/user/1000/podman/podman.sock \
TESTCONTAINERS_RYUK_DISABLED=true \
JAVA_HOME=/home/apollo/.jdks/openjdk-21.0.2 \
./mvnw test
```

---

## Further Documentation

- [Architecture & Mermaid Diagrams (docs/ARCHITECTURE.md)](docs/ARCHITECTURE.md) – Detailed system architecture, ingestion pipeline, hybrid RRF search, ER diagram, embedding providers, and complete REST & MCP reference.
- [Roadmap & Backlog (TODO.md)](TODO.md) – Completed Phase 2 milestones and planned future upgrades (e.g., Docling sidecar, cloud OCR, in-place Markdown editing).
