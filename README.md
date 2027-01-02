# RulesLawyer

[![Java 21](https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Spring Boot 4.2](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PostgreSQL 17 + pgvector](https://img.shields.io/badge/PostgreSQL%2017-pgvector-4169E1?logo=postgresql&logoColor=white)](https://github.com/pgvector/pgvector)
[![MCP Server](https://img.shields.io/badge/MCP-Stateless%20HTTP-7B42BC)](https://modelcontextprotocol.io/)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

**RulesLawyer** is a self-hosted rulebook library, hybrid search backend, interactive REST/Swagger UI, and **Model Context Protocol (MCP)** server for tabletop roleplaying games (TTRPGs).

Instead of relying on an AI assistant's fuzzy memory of game rules, RulesLawyer lets you upload your own PDF or Markdown rulebooks, preserves their chapter hierarchy, and makes every rule, spell, statblock, and table searchable via **Swagger UI**, a **REST API**, and **MCP tools** for LLM assistants.

> [!NOTE]
> RulesLawyer is in active development and currently offered as an early preview. APIs, configuration options, and resource profiles may evolve between releases. See [`TODO`](TODO.md).

> [!WARNING]
> **Unsecured Endpoints & Copyright Notice:** All REST endpoints (`/api/rulebooks/**`), **Swagger UI** (`/swagger-ui/**`), and **MCP** (`/mcp`) currently have **no built-in authentication or authorization**. Anyone who can reach the server can upload, delete, or re-embed rulebooks and download the full converted Markdown of any stored book via `GET /api/rulebooks/{rulebookId}/markdown`.
>
> **Do not upload copyrighted or commercially licensed material** unless the instance is strictly private. Keep the default `127.0.0.1` localhost binding or place an authenticated TLS reverse proxy (e.g., Caddy, Nginx, Authelia) in front of the service until built-in authentication is implemented.

## Contents

- [How It Works](#how-it-works)
- [Quickstart](#quickstart)
- [Using RulesLawyer](#using-ruleslawyer)
- [Embedding Providers & Memory Profiles](#embedding-providers--memory-profiles)
- [Configuration & Tech Stack](#configuration--tech-stack)
- [Development & Testing](#development--testing)
- [Documentation, License & Attribution](#documentation-license--attribution)

---

## How It Works

1. **Upload a rulebook** as a `.pdf` file or directly as `.md` / `text/markdown`.
2. **Structured Markdown & hierarchy:** PDFs are converted into clean Markdown (preserving headings and optional `<!-- page: N -->` markers), saved on disk, and split into chapters/sections (`rulebook_sections`) and searchable paragraphs/chunks (`rule_chunks`).
3. **Hybrid search (keyword + semantic):** Every search combines PostgreSQL full-text search (for exact spell names, dice rolls like `1d6`, or DCs) with `pgvector` semantic similarity search (for natural-language and cross-language queries like German questions against English books).
4. **Read exact context:** Clients or AI assistants can browse the table of contents, fetch a full chapter (including subsections), or inspect a single paragraph with neighboring context before and after.

### Key Features

- **Built-in Swagger UI & OpenAPI 3:** Explore and test every REST endpoint directly in the browser—upload rulebooks, poll import jobs, search, inspect chapters, switch languages, or trigger re-embedding without writing `curl` commands.
- **PDF & Direct Markdown Ingestion:** Embedded OpenDataLoader PDF (configurable `readingOrder`, `useStructTree`, header/footer handling), optional `docling-serve` sidecar with automatic fallback, direct `.md`/`text/markdown` upload, and async-by-default PDF imports (`202 Accepted` + job polling; `?async=false` for sync).
- **Multilingual Hybrid Search (`HYBRID`, `KEYWORD`, `SEMANTIC`):** Combines `simple` + per-rulebook PostgreSQL full-text search (29 built-in Snowball languages via `RULESLAWYER_FTS_DEFAULT_LANGUAGE`, upload `language`, or `PATCH /api/rulebooks/{id}/language`) with 384-dimensional `pgvector` embeddings via Reciprocal Rank Fusion (RRF).
- **Token-Efficient Navigation:** Filterable and bounded table of contents (`query`, `maxDepth`, `limit`, `offset`), chunk-paginated section reads (`maxChars`, `offsetChunks`), and chunk-level neighbor context (`0`–`3`).
- **Flexible 384d Embedding Providers:** `google-genai`, `openai`, local ONNX `transformers`, or `none` — switchable anytime with in-place `re-embed`.
- **Stateless MCP Server (`rules-lawyer`):** Exposes 5 tools (`list_rulebooks`, `search_rules`, `get_rulebook_toc`, `get_rulebook_section`, `get_rule_chunk`) over HTTP/WebMVC at `/mcp` for AI clients.

---

## Quickstart

### Option 1: Docker Compose (Recommended)

**Prerequisites:** Docker (with Compose v2).

1. **Clone the repository and create your local override file** (never edit [`compose.yaml`](compose.yaml) directly):

   ```bash
   git clone https://github.com/Apollo-55/RulesLawyer.git
   cd RulesLawyer
   cp compose.override.example.yaml compose.override.yaml
   ```

   Edit `compose.override.yaml` (gitignored) to set a strong `POSTGRES_PASSWORD` and pick your embedding profile (Google Gemini is enabled by default for low RAM usage; local ONNX and OpenAI examples are included as commented blocks). Alternatively, skip creating an override file to run `compose.yaml` as-is in keyword-only mode (`RULESLAWYER_EMBEDDING_PROVIDER: none`).

2. **Build and start PostgreSQL (`pgvector`) + RulesLawyer:**

   ```bash
   docker compose up -d --build
   ```

3. **Verify the service is healthy:**

   ```bash
   curl http://127.0.0.1:8080/actuator/health
   # Expected: {"groups":["liveness","readiness"],"status":"UP"}
   ```

4. **Open the available endpoints:**

   | Service | URL |
   |---|---|
   | **Swagger UI** | http://127.0.0.1:8080/swagger-ui/index.html (or `/swagger-ui.html`) |
   | **OpenAPI 3 Spec** | http://127.0.0.1:8080/v3/api-docs |
   | **MCP Server** | http://127.0.0.1:8080/mcp |
   | **Health Check** | http://127.0.0.1:8080/actuator/health |

5. *(Optional)* **Enable the Docling-Serve PDF extractor sidecar:**

   Uncomment the `docling-serve` section and `RULESLAWYER_PDF_EXTRACTOR: docling` variables in `compose.override.yaml`, then start with the `docling` profile:

   ```bash
   docker compose --profile docling up -d
   ```

   - **Low-RAM idle unload:** `compose.yaml` sets `DOCLING_SERVE_IDLE_UNLOAD_SECONDS: "300"`, `DOCLING_SERVE_OPTIONS_CACHE_SIZE: "1"`, `DOCLING_SERVE_ENG_LOC_NUM_WORKERS: "1"`, `UVICORN_WORKERS: "1"`, and `mem_limit: 4096m`, unloading Docling models after 5 minutes of inactivity and caching weights in the `ruleslawyer_docling_cache` volume.
   - **Automatic fallback:** With `RULESLAWYER_PDF_DOCLING_FALLBACK_TO_OPEN_DATA_LOADER=true` (the default), RulesLawyer automatically falls back to embedded OpenDataLoader if `docling-serve` is unreachable, times out, or returns an error.
   - **Optional GPU acceleration:** Commented examples in [`compose.override.example.yaml`](compose.override.example.yaml) show switching the image to NVIDIA CUDA (`quay.io/docling-project/docling-serve-cu126:latest`, via `deploy.resources.reservations.devices`) or AMD ROCm (`quay.io/docling-project/docling-serve-rocm:latest`, with `/dev/kfd` and `/dev/dri`).

### Option 2: Local Development (JDK 21)

**Prerequisites:** Java 21 (`JDK 21`) and Docker for PostgreSQL 17 with `pgvector`.

1. **Start only PostgreSQL** (publish port `5432` in `compose.override.yaml`, or start a standalone container):

   ```bash
   docker run -d --name ruleslawyer-postgres \
     -e POSTGRES_DB=ruleslawyer \
     -e POSTGRES_USER=ruleslawyer \
     -e POSTGRES_PASSWORD=ruleslawyer \
     -p 127.0.0.1:5432:5432 \
     -v ruleslawyer_pgdata:/var/lib/postgresql/data \
     docker.io/pgvector/pgvector:pg17
   ```

2. **Run the Spring Boot application with JDK 21:**

   ```bash
   ./mvnw spring-boot:run
   ```

3. Flyway applies [`V1__init_schema.sql`](src/main/resources/db/migration/V1__init_schema.sql) automatically on startup, and stored `.md` files are written to `./data/markdown`.

---

## Using RulesLawyer

### Interactive API UI (Swagger UI)

RulesLawyer ships with **Swagger UI** (`springdoc-openapi-starter-webmvc-ui`), so you can explore and execute every REST endpoint directly from your browser—including PDF/Markdown uploads, async import job polling, hybrid search, TOC/section/chunk browsing, language switching, re-embedding, Markdown download, and deletion:

- **Swagger UI:** http://127.0.0.1:8080/swagger-ui/index.html *(also redirects from `/swagger-ui.html`)*
- **OpenAPI 3 JSON:** http://127.0.0.1:8080/v3/api-docs

### REST API Examples (`curl`)

#### Upload a Rulebook

**From PDF (async by default):**

The repository includes the CC-BY-4.0 licensed [`SRD_CC_v5.2.1.pdf`](src/test/resources/SRD_CC_v5.2.1.pdf) as a sample file (see [`NOTICE.md`](NOTICE.md)).

```bash
# Returns 202 Accepted with Location: /api/rulebooks/jobs/<jobId>
# (Pass ?async=false for synchronous 201 Created)
curl -i -X POST http://127.0.0.1:8080/api/rulebooks \
  -F "file=@src/test/resources/SRD_CC_v5.2.1.pdf" \
  -F "title=System Reference Document 5.2.1" \
  -F "gameSystem=D&D 5e (2024)" \
  -F "language=en"

# Poll job status (QUEUED -> EXTRACTING -> PARSING -> EMBEDDING -> COMPLETED | FAILED)
curl http://127.0.0.1:8080/api/rulebooks/jobs/<jobId>

# List all tracked import jobs (newest first)
curl http://127.0.0.1:8080/api/rulebooks/jobs
```

Optional PDF upload parameters:
- `language`: PostgreSQL FTS config (`german`), ISO code (`de`), BCP-47 tag (`de-DE`), or `simple` (defaults to `RULESLAWYER_FTS_DEFAULT_LANGUAGE`, `english`).
- `extractor`: `opendataloader`, `docling`, or `mistral-ocr` (plus any custom registered `NamedRulebookExtractor`).
- `readingOrder`: `xycut` or `off` (OpenDataLoader).
- `useStructTree`: `true` or `false` (OpenDataLoader).
- `async`: defaults to `true` for PDFs and `false` for Markdown; invalid PDFs or options fail fast with `400 Bad Request` before queuing.

**Directly from a Markdown file (sync by default; pass `?async=true` for async):**

For the most reliable results, use Docling or a similar tool to generate Markdown manually, check the Markdown for errors or conversion artifacts, then upload the Markdown file directly. This currently works better than relying on PDF conversion during upload.

```bash
# Multipart .md upload (skips PDF extraction)
curl -X POST http://127.0.0.1:8080/api/rulebooks \
  -F "file=@house-rules.md" \
  -F "title=House Rules" \
  -F "gameSystem=D&D 5e"

# Or raw Markdown request body
curl -X POST "http://127.0.0.1:8080/api/rulebooks?title=House%20Rules&gameSystem=D%26D%205e" \
  -H "Content-Type: text/markdown" \
  --data-binary @house-rules.md
```

#### Search, Browse & Manage

```bash
# Hybrid search (default: keyword + vector RRF)
curl -G http://127.0.0.1:8080/api/rulebooks/search \
  --data-urlencode "query=falling damage" \
  --data-urlencode "mode=HYBRID" \
  --data-urlencode "maxResults=5"

# List all rulebooks (optional ?gameSystem=... filter)
curl http://127.0.0.1:8080/api/rulebooks

# Get Table of Contents (optional ?query=, ?maxDepth=, ?limit=100, ?offset=0; returns totalEntries, truncated, entries)
curl "http://127.0.0.1:8080/api/rulebooks/1/toc?query=Combat&maxDepth=2&limit=50"

# Read a chapter or section (optional ?includeSubsections=true, ?maxChars=12000, ?offsetChunks=0)
curl "http://127.0.0.1:8080/api/rulebooks/1/sections/42?includeSubsections=true&maxChars=12000"

# Read a specific chunk with surrounding context chunks (0..3)
curl "http://127.0.0.1:8080/api/rulebooks/1/chunks/105?context=1"

# Switch FTS language for an existing rulebook without re-uploading
curl -X PATCH "http://127.0.0.1:8080/api/rulebooks/1/language?language=german"

# Download the stored Markdown file
curl "http://127.0.0.1:8080/api/rulebooks/1/markdown?download=true" -o rulebook.md

# Delete a rulebook (removes DB rows and stored .md file)
curl -X DELETE http://127.0.0.1:8080/api/rulebooks/1
```

### MCP Server (for AI Assistants)

RulesLawyer exposes a stateless Spring AI MCP server at `http://127.0.0.1:8080/mcp` (`name: rules-lawyer`, `protocol: STATELESS`) with five tools:

| Tool | Purpose |
|---|---|
| `list_rulebooks` | List loaded rulebooks, optionally filtered by `gameSystem`. |
| `search_rules` | Search rules using `HYBRID` (default), `KEYWORD`, or `SEMANTIC` mode with pagination. |
| `get_rulebook_toc` | Retrieve a filtered and bounded table of contents (`query`, `maxDepth`, `limit` default 100 / max 500, `offset`) with `totalEntries` and `truncated`. |
| `get_rulebook_section` | Read a size-bounded page of a chapter/section by `sectionId` (`includeSubsections`, `maxChars` default 12000 / max 50000, `offsetChunks`, `nextOffsetChunks`). |
| `get_rule_chunk` | Read a specific chunk by `chunkId` with optional neighboring context (`0`–`3`). |

---

## Embedding Providers & Memory Profiles

Every embedding provider is configured to emit **384-dimensional vectors**, so the database schema stays identical when switching providers.

| Provider (`RULESLAWYER_EMBEDDING_PROVIDER`) | Model | Typical App RAM | Best For |
|---|---|---|---|
| `google-genai` *(default in `compose.override.example.yaml`)* | `gemini-embedding-001` (384d) | **~330–400 MB** (`-Xmx512m`) | Low-RAM CPU VMs (e.g., 8 GB RAM), fast imports, strong cross-language (e.g., DE → EN) search |
| `openai` | `text-embedding-3-small` (384d) | **~330–400 MB** (`-Xmx512m`) | Cloud alternative to Gemini with 384d Matryoshka vectors |
| `transformers` *(default in `application.yaml`)* | Local ONNX `Xenova/multilingual-e5-small` | **~1.5–4.8 GB** *(lower with `model_quantized.onnx`, `batch-size: 8`, `-Xmx1024m`)* | 100% offline / no external API calls |
| `none` *(default in base `compose.yaml`)* | Disabled | **~300 MB** (`-Xmx384m`) | Minimal footprint, exact keyword/full-text search only |

### Switching Providers & Re-Embedding

Update `RULESLAWYER_EMBEDDING_PROVIDER` (and the API key if using a cloud provider), restart RulesLawyer, and recompute vectors for existing books in place without re-uploading any PDFs:

```bash
# Re-embed all rulebooks
curl -X POST http://127.0.0.1:8080/api/rulebooks/re-embed

# Re-embed a single rulebook
curl -X POST http://127.0.0.1:8080/api/rulebooks/1/re-embed
```

Imports use a **two-phase persist-before-embed** flow: the rulebook metadata, sections, chunks, and Markdown file are durably committed *before* embedding calls run (outside any database transaction). If embedding still fails after rate-limit retries are exhausted, the rulebook stays saved and searchable in `KEYWORD` mode (`embeddingModel: null`), and the error points to `POST /api/rulebooks/{id}/re-embed` to retry only the embedding step. Re-embedding also computes new vectors outside any database transaction before replacing old ones, so a failed re-embed leaves existing vectors intact.

---

## Configuration & Tech Stack

### Tech Stack

| Layer | Technology |
|---|---|
| Language & Framework | Java 21, Spring Boot 4.2.0, Spring AI 2.1.0 |
| Database & Migrations | PostgreSQL 17 (`docker.io/pgvector/pgvector:pg17`), `pgvector` (HNSW `vector_cosine_ops`, `vector(384)`), `tsvector` + GIN, `pg_trgm`, Flyway |
| PDF & Markdown | `opendataloader-pdf-core` 2.5.0, Apache PDFBox 3.0.3, optional `docling-serve` sidecar, optional Mistral OCR cloud API (`AbstractCloudRulebookExtractor` plugin base) |
| Embeddings | Spring AI Transformers ONNX, Google GenAI Embedding, OpenAI Embedding |
| API & MCP | Spring WebMVC (`200MB` default multipart limit), Springdoc OpenAPI / Swagger UI 3.3.0, Spring AI MCP Server WebMVC (`STATELESS`), Spring Boot Actuator (`health`, `info`) |
| Testing | JUnit 5, Testcontainers (`pgvector/pgvector:pg17`), MockMvc |

<details>
<summary><strong>Key Environment Variables</strong></summary>

| Variable | Default | Description |
|---|---|---|
| `POSTGRES_HOST` / `POSTGRES_PORT` / `POSTGRES_DB` | `localhost` / `5432` / `ruleslawyer` | PostgreSQL connection target |
| `POSTGRES_USER` / `POSTGRES_PASSWORD` | `ruleslawyer` / `ruleslawyer` | PostgreSQL credentials |
| `RULESLAWYER_SHOW_SQL` | `false` | Log Hibernate SQL statements |
| `RULESLAWYER_MARKDOWN_DIR` | `./data/markdown` | Directory where stored `.md` files are written |
| `RULESLAWYER_MAX_UPLOAD_SIZE` | `200MB` | Maximum multipart file/request upload size for PDF and Markdown uploads |
| `RULESLAWYER_IMPORT_JOBS_MAX_CONCURRENCY` | `1` | Maximum concurrent background import jobs (`?async=true`) |
| `RULESLAWYER_PDF_EXTRACTOR` | `opendataloader` | Default PDF extraction backend (`opendataloader`, `docling`, or `mistral-ocr`) |
| `RULESLAWYER_PDF_READING_ORDER` | `xycut` | OpenDataLoader reading order (`xycut` or `off`) |
| `RULESLAWYER_PDF_USE_STRUCT_TREE` | `true` | Whether OpenDataLoader uses the PDF structure tree when present |
| `RULESLAWYER_PDF_INCLUDE_HEADER_FOOTER` | `false` | Whether OpenDataLoader includes detected page headers and footers |
| `RULESLAWYER_PDF_THREADS` | `1` | Worker thread count passed to OpenDataLoader |
| `RULESLAWYER_PDF_DOCLING_URL` | `http://localhost:5001` | Base URL of optional `docling-serve` sidecar |
| `RULESLAWYER_PDF_DOCLING_FALLBACK_TO_OPEN_DATA_LOADER` | `true` | Fall back to OpenDataLoader when Docling-Serve fails |
| `RULESLAWYER_PDF_DOCLING_TIMEOUT_SECONDS` | `3600` | Overall deadline (in seconds) for submitting and polling a Docling-Serve async task |
| `RULESLAWYER_PDF_DOCLING_DO_OCR` | `false` | Enable OCR inside Docling-Serve |
| `RULESLAWYER_PDF_DOCLING_PAGE_BREAK_PLACEHOLDER` | `<!-- ruleslawyer-page-break -->` | Placeholder rewritten to sequential `<!-- page: N -->` markers |
| `RULESLAWYER_PDF_CLOUD_MAX_RETRIES` | `4` | Max retry attempts for cloud PDF extractors on HTTP `429`/`502`/`503`/`504` and network errors |
| `RULESLAWYER_PDF_CLOUD_INITIAL_RETRY_DELAY_MS` | `1000` | Initial exponential backoff delay (ms) for cloud PDF extractors when no `Retry-After` header is present |
| `RULESLAWYER_PDF_CLOUD_MAX_RETRY_DELAY_MS` | `30000` | Maximum retry delay cap (ms) for cloud PDF extractors |
| `MISTRAL_API_KEY` | `disabled` | Mistral API key enabling the `mistral-ocr` cloud extractor (keep private; PDFs are sent externally when used) |
| `RULESLAWYER_PDF_MISTRAL_BASE_URL` | `https://api.mistral.ai` | Base URL for the Mistral OCR API |
| `RULESLAWYER_PDF_MISTRAL_MODEL` | `mistral-ocr-latest` | Mistral OCR model identifier |
| `RULESLAWYER_PDF_MISTRAL_TIMEOUT_SECONDS` | `600` | Overall timeout deadline (seconds) for Mistral OCR upload, retries, and conversion |
| `RULESLAWYER_PDF_MISTRAL_MAX_CHUNK_BYTES` | `41943040` | Split threshold in bytes (40 MiB, safely below Mistral's 50 MB limit) |
| `RULESLAWYER_PDF_MISTRAL_MAX_PAGES_PER_CHUNK` | `500` | Maximum pages per Mistral OCR request chunk |
| `RULESLAWYER_PDF_MISTRAL_DELETE_UPLOADED_FILE` | `true` | Delete temporary uploaded PDFs from Mistral after OCR finishes |
| `RULESLAWYER_PDF_MISTRAL_FALLBACK_TO_OPEN_DATA_LOADER` | `false` | Fall back to OpenDataLoader on runtime Mistral OCR errors (disabled by default so scanned PDFs fail visibly) |
| `RULESLAWYER_FTS_DEFAULT_LANGUAGE` | `english` | Default PostgreSQL FTS language for rulebooks uploaded without an explicit `language` |
| `RULESLAWYER_EMBEDDING_PROVIDER` | `transformers` | `transformers`, `google-genai`, `openai`, or `none` |
| `RULESLAWYER_EMBEDDING_BATCH_SIZE` | `64` | Chunks embedded per batch (use `8` to reduce local ONNX RAM spikes) |
| `RULESLAWYER_EMBEDDING_MAX_RETRIES` | `6` | Maximum retries per batch on embedding API rate-limit errors (e.g., HTTP 429 / `RESOURCE_EXHAUSTED`) |
| `RULESLAWYER_EMBEDDING_INITIAL_RETRY_DELAY_MS` | `2000` | Initial exponential backoff delay (ms) when no server `retryDelay` hint is present |
| `RULESLAWYER_EMBEDDING_MAX_RETRY_DELAY_MS` | `60000` | Maximum retry delay cap (ms) for both parsed `retryDelay` hints and exponential backoff |
| `RULESLAWYER_EMBEDDING_BATCH_DELAY_MS` | `0` | Optional fixed pause (ms) between consecutive embedding batches to stay under API rate limits |
| `RULESLAWYER_TRANSFORMER_MODEL_URI` | `Xenova/multilingual-e5-small` (`onnx/model.onnx`) | ONNX model URI (can point to `model_quantized.onnx` or a local file) |
| `RULESLAWYER_TRANSFORMER_TOKENIZER_URI` | `Xenova/multilingual-e5-small` (`tokenizer.json`) | Tokenizer URI for the local ONNX embedding model |
| `RULESLAWYER_TRANSFORMER_CACHE_DIR` | `./data/model-cache` | Local cache directory for downloaded ONNX model/tokenizer |
| `GEMINI_API_KEY` / `GOOGLE_API_KEY` | `disabled` | Google GenAI API key (`GEMINI_API_KEY` takes precedence) |
| `RULESLAWYER_GEMINI_MODEL` | `gemini-embedding-001` | Google GenAI embedding model (384 dims) |
| `OPENAI_API_KEY` | `disabled` | OpenAI key (uses `text-embedding-3-small`, 384 dims) |
| `JAVA_TOOL_OPTIONS` | *(container default: `-XX:MaxRAMPercentage=65.0 ...`)* | Heap and GC tuning for JVM containers |

</details>

---

## Development & Testing

Integration and E2E tests spin up a `pgvector/pgvector:pg17` container automatically via Testcontainers ([`AbstractPostgresIntegrationTest`](src/test/java/io/github/apollo55/ruleslawyer/AbstractPostgresIntegrationTest.java)) using a fast deterministic test `EmbeddingModel` ([`TestEmbeddingConfig`](src/test/java/io/github/apollo55/ruleslawyer/TestEmbeddingConfig.java)).

```bash
./mvnw test
```

---

## Documentation, License & Attribution

- [Architecture & Mermaid Diagrams (`docs/ARCHITECTURE.md`)](docs/ARCHITECTURE.md) – System architecture, ingestion pipelines, hybrid RRF SQL flow, database ER diagram, and complete REST & MCP specifications.
- [Roadmap & Backlog (`TODO.md`)](TODO.md) – Completed milestones and planned future upgrades (authentication, web UI, Foundry VTT module, cloud OCR, in-place Markdown re-indexing).
- [License (`LICENSE`)](LICENSE) – RulesLawyer source code is licensed under the **MIT License**.
- [Attribution Notice (`NOTICE.md`)](NOTICE.md) – Creative Commons Attribution 4.0 (CC-BY-4.0) notice for the included SRD 5.2.1 test material.
