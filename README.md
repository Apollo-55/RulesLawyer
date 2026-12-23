# RulesLawyer

> [!NOTE]
> The system is currently evaluated and tested for resource consumption and usability as part of ongoing development.

**RulesLawyer** is a self-hosted rulebook library, search backend, and **Model Context Protocol (MCP)** server for tabletop roleplaying games (TTRPGs).

Instead of relying on an AI assistant's fuzzy memory of game rules, RulesLawyer lets you upload your own PDF or Markdown rulebooks, preserves their chapter hierarchy, and makes every rule, spell, statblock, and table searchable via both a **REST API** and **MCP tools** for LLM assistants.

> [!WARNING]
> **Unsecured Endpoints & Copyright Notice:** All REST endpoints (`/api/rulebooks/**`) and MCP tools currently have **no authentication or authorization**. Anyone who can reach the server can upload, delete, or re-embed rulebooks and **easily download the full converted Markdown** of any stored book via `GET /api/rulebooks/{rulebookId}/markdown`.
>
> **Do not upload copyrighted or commercially licensed material** unless the instance is strictly private. Keep the default `127.0.0.1` localhost binding or place an authenticated TLS reverse proxy (e.g., Caddy, Nginx, Authelia) in front of the service until built-in authentication is implemented.

---

## How It Works

1. **Upload a rulebook** as a `.pdf` file or directly as `.md` / `text/markdown`.
2. **Structured Markdown & hierarchy:** PDFs are converted into clean Markdown (preserving headings and optional `<!-- page: N -->` markers), saved on disk, and split into chapters/sections (`rulebook_sections`) and searchable paragraphs/chunks (`rule_chunks`).
3. **Hybrid search (keyword + semantic):** Every search combines PostgreSQL full-text search (for exact spell names, dice rolls like `1d6`, or DCs) with `pgvector` semantic similarity search (for natural-language and cross-language queries like German questions against English books).
4. **Read exact context:** Clients or AI assistants can browse the table of contents, fetch a full chapter (including subsections), or inspect a single paragraph with neighboring context before and after.

### Key Features

- **PDF & Direct Markdown Ingestion:** Embedded OpenDataLoader PDF (configurable `readingOrder` & `useStructTree`), optional `docling-serve` sidecar with automatic fallback, direct `.md`/`text/markdown` upload, and async-by-default PDF imports (`202 Accepted` + job polling; `?async=false` for sync).
- **Multilingual Hybrid Search (`HYBRID`, `KEYWORD`, `SEMANTIC`):** Combines `simple` + per-rulebook PostgreSQL full-text search (29 built-in Snowball languages via `RULESLAWYER_FTS_DEFAULT_LANGUAGE`, upload `language`, or `PATCH /api/rulebooks/{id}/language`) with 384-dimensional `pgvector` embeddings via Reciprocal Rank Fusion (RRF).
- **Token-Efficient Navigation:** Filterable and bounded table of contents (`query`, `maxDepth`, `limit`, `offset`), chunk-paginated section reads (`maxChars`, `offsetChunks`), and chunk-level neighbor context (`0`–`3`).
- **Flexible Embedding Providers:** `google-genai`, `openai`, local ONNX `transformers`, or `none` — switchable anytime with in-place `re-embed`.
- **Stateless MCP Server (`rules-lawyer`):** Exposes 5 tools (`list_rulebooks`, `search_rules`, `get_rulebook_toc`, `get_rulebook_section`, `get_rule_chunk`) over HTTP/WebMVC for AI clients.

---

## Installation & Quickstart

### Option 1: Docker / Podman Compose (Recommended)

**Prerequisites:** Docker (with Compose v2) or Podman (with `podman-compose`).

1. **Clone the repository and create your local override file** (never edit [`compose.yaml`](compose.yaml) directly):

   ```bash
   cp compose.override.example.yaml compose.override.yaml
   ```

   Edit `compose.override.yaml` (gitignored) to set a strong `POSTGRES_PASSWORD` and pick your embedding profile (Google Gemini is enabled by default for low RAM on an 8 GB VM; local ONNX and OpenAI examples are included as commented blocks). Or skip creating an override file to run `compose.yaml` as-is in keyword-only mode (`RULESLAWYER_EMBEDDING_PROVIDER: none`).

2. **Build and start PostgreSQL (`pgvector`) + RulesLawyer:**

   ```bash
   docker compose up -d --build
   # or, if podman-compose is installed:
   podman compose up -d --build
   ```

3. **Verify the service is healthy:**

   ```bash
   curl http://127.0.0.1:8080/actuator/health
   # Expected: {"groups":["liveness","readiness"],"status":"UP"}
   ```

4. *(Optional)* **Enable the Docling-Serve PDF extractor sidecar:**

   Uncomment the `docling-serve` section and `RULESLAWYER_PDF_EXTRACTOR: docling` variables in `compose.override.yaml`, then start with the `docling` profile:

   ```bash
  docker compose --profile docling up -d
    ```

   - **Low-RAM idle unload:** `compose.yaml` sets `DOCLING_SERVE_IDLE_UNLOAD_SECONDS: "300"`, `DOCLING_SERVE_OPTIONS_CACHE_SIZE: "1"`, `DOCLING_SERVE_ENG_LOC_NUM_WORKERS: "1"`, `UVICORN_WORKERS: "1"`, and `mem_limit: 4096m`, unloading Docling models after 5 minutes of inactivity and caching weights in the `ruleslawyer_docling_cache` volume.
   - **Automatic fallback:** With `RULESLAWYER_PDF_DOCLING_FALLBACK_TO_OPEN_DATA_LOADER=true` (the default), RulesLawyer automatically falls back to embedded OpenDataLoader if `docling-serve` is unreachable, times out, or returns an error.
   - **Optional GPU acceleration:** Commented examples in [`compose.override.example.yaml`](compose.override.example.yaml) show switching the image to NVIDIA CUDA (`quay.io/docling-project/docling-serve-cu126:latest`, via Podman CDI or Docker `deploy.resources.reservations.devices`) or AMD ROCm (`quay.io/docling-project/docling-serve-rocm:latest`, with `/dev/kfd` and `/dev/dri`).

---

### Option 2: Linux VM with Rootless Podman (systemd Quadlets)

If your Linux VM uses rootless Podman without `podman-compose`, ready-made systemd Quadlet unit files are included under [`deploy/quadlet/`](deploy/quadlet/README.md). They manage persistent volumes, the internal network, resource limits, and automatic restarts on boot.

See [`deploy/quadlet/README.md`](deploy/quadlet/README.md) for the step-by-step setup.

---

### Option 3: Local Development (JDK 21)

**Prerequisites:** Java 21 (`JDK 21`) and Docker or Podman for PostgreSQL 17 with `pgvector`.

1. **Start only PostgreSQL** (publish port `5432` in `compose.override.yaml`, or start a standalone container):

   ```bash
   podman run -d --name ruleslawyer-postgres \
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

   *(Ensure `JAVA_HOME` points to JDK 21 if your system default Java is older.)*

   Flyway applies [`V1__init_schema.sql`](src/main/resources/db/migration/V1__init_schema.sql) automatically on startup, and stored `.md` files are written to `./data/markdown`.

---

## Usage Examples

### Upload a Rulebook

**From PDF (async by default):**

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
- `extractor`: `opendataloader` or `docling`.
- `readingOrder`: `xycut` or `off` (OpenDataLoader).
- `useStructTree`: `true` or `false` (OpenDataLoader).
- `async`: defaults to `true` for PDFs and `false` for Markdown; invalid PDFs or options fail fast with `400 Bad Request` before queuing.

**Directly from a Markdown file (sync by default; pass `?async=true` for async):**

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

### Search & Read Content

```bash
# Hybrid search (default: keyword + vector RRF)
curl -G http://127.0.0.1:8080/api/rulebooks/search \
  --data-urlencode "query=falling damage" \
  --data-urlencode "mode=HYBRID" \
  --data-urlencode "maxResults=5"

# List all rulebooks (optional ?gameSystem=... filter)
curl http://127.0.0.1:8080/api/rulebooks

# Get Table of Contents (optional ?query=, ?maxDepth=, ?limit=100, ?offset=0; returns totalEntries, truncated, entries)
curl "http://127.0.0.1:8080/api/rulebooks/1/toc?query=Heiltrank&maxDepth=2&limit=50"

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

### MCP Server Tools (for AI Assistants)

RulesLawyer exposes a stateless Spring AI MCP server (`name: rules-lawyer`, `protocol: STATELESS`) with five tools:

| Tool | Purpose |
|---|---|
| `list_rulebooks` | List loaded rulebooks, optionally filtered by `gameSystem`. |
| `search_rules` | Search rules using `HYBRID` (default), `KEYWORD`, or `SEMANTIC` mode with pagination. |
| `get_rulebook_toc` | Retrieve a filtered and bounded table of contents (`query`, `maxDepth`, `limit` default 100 / max 500, `offset`) with `totalEntries` and `truncated`. |
| `get_rulebook_section` | Read a size-bounded page of a chapter/section by `sectionId` (`includeSubsections`, `maxChars` default 12000 / max 50000, `offsetChunks`, `nextOffsetChunks`). |
| `get_rule_chunk` | Read a specific chunk by `chunkId` with optional neighboring context (`0`–`3`). |

---

## Embedding Providers & VM Memory Profiles

Every embedding provider is configured to emit **384-dimensional vectors**, so the database schema stays identical when switching providers.

| Provider (`RULESLAWYER_EMBEDDING_PROVIDER`) | Model | Typical App RAM | Best For |
|---|---|---|---|
| `google-genai` *(default in `compose.override.example.yaml`)* | `gemini-embedding-001` (384d) | **~330–400 MB** (`-Xmx512m`) | **8 GB CPU VMs**, fast imports, strong cross-language (e.g., DE → EN) search |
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

## Technical Details

### Tech Stack

| Layer | Technology |
|---|---|
| Language & Framework | Java 21, Spring Boot 4.2.0, Spring AI 2.1.0 |
| Database & Migrations | PostgreSQL 17 (`docker.io/pgvector/pgvector:pg17`), `pgvector` (HNSW `vector_cosine_ops`, `vector(384)`), `tsvector` + GIN, `pg_trgm`, Flyway |
| PDF & Markdown | `opendataloader-pdf-core` 2.5.0, Apache PDFBox 3.0.3, optional `docling-serve` sidecar |
| Embeddings | Spring AI Transformers ONNX, Google GenAI Embedding, OpenAI Embedding |
| API & MCP | Spring WebMVC (`200MB` default multipart limit), Spring AI MCP Server WebMVC (`STATELESS`), Spring Boot Actuator (`health`, `info`) |
| Testing | JUnit 5, Testcontainers (`pgvector/pgvector:pg17`), MockMvc |

### Key Environment Variables

| Variable | Default | Description |
|---|---|---|
| `POSTGRES_HOST` / `POSTGRES_PORT` / `POSTGRES_DB` | `localhost` / `5432` / `ruleslawyer` | PostgreSQL connection target |
| `POSTGRES_USER` / `POSTGRES_PASSWORD` | `ruleslawyer` / `ruleslawyer` | PostgreSQL credentials |
| `RULESLAWYER_MARKDOWN_DIR` | `./data/markdown` | Directory where stored `.md` files are written |
| `RULESLAWYER_MAX_UPLOAD_SIZE` | `200MB` | Maximum multipart file/request upload size for PDF and Markdown uploads |
| `RULESLAWYER_IMPORT_JOBS_MAX_CONCURRENCY` | `1` | Maximum concurrent background import jobs (`?async=true`) |
| `RULESLAWYER_PDF_EXTRACTOR` | `opendataloader` | Default PDF extraction backend (`opendataloader` or `docling`) |
| `RULESLAWYER_PDF_READING_ORDER` | `xycut` | OpenDataLoader reading order (`xycut` or `off`) |
| `RULESLAWYER_PDF_USE_STRUCT_TREE` | `true` | Whether OpenDataLoader uses the PDF structure tree when present |
| `RULESLAWYER_PDF_DOCLING_URL` | `http://localhost:5001` | Base URL of optional `docling-serve` sidecar |
| `RULESLAWYER_PDF_DOCLING_FALLBACK_TO_OPEN_DATA_LOADER` | `true` | Fall back to OpenDataLoader when Docling-Serve fails |
| `RULESLAWYER_PDF_DOCLING_TIMEOUT_SECONDS` | `3600` | Overall deadline (in seconds) for submitting and polling a Docling-Serve async task |
| `RULESLAWYER_PDF_DOCLING_DO_OCR` | `false` | Enable OCR inside Docling-Serve |
| `RULESLAWYER_FTS_DEFAULT_LANGUAGE` | `english` | Default PostgreSQL FTS language for rulebooks uploaded without an explicit `language` |
| `RULESLAWYER_EMBEDDING_PROVIDER` | `transformers` | `transformers`, `google-genai`, `openai`, or `none` |
| `RULESLAWYER_EMBEDDING_BATCH_SIZE` | `64` | Chunks embedded per batch (use `8` to reduce local ONNX RAM spikes) |
| `RULESLAWYER_EMBEDDING_MAX_RETRIES` | `6` | Maximum retries per batch on embedding API rate-limit errors (e.g., HTTP 429 / `RESOURCE_EXHAUSTED`) |
| `RULESLAWYER_EMBEDDING_INITIAL_RETRY_DELAY_MS` | `2000` | Initial exponential backoff delay (ms) when no server `retryDelay` hint is present |
| `RULESLAWYER_EMBEDDING_MAX_RETRY_DELAY_MS` | `60000` | Maximum retry delay cap (ms) for both parsed `retryDelay` hints and exponential backoff |
| `RULESLAWYER_EMBEDDING_BATCH_DELAY_MS` | `0` | Optional fixed pause (ms) between consecutive embedding batches to stay under API rate limits |
| `RULESLAWYER_TRANSFORMER_MODEL_URI` | `Xenova/multilingual-e5-small` (`model.onnx`) | ONNX model URI (can point to `model_quantized.onnx` or a local file) |
| `RULESLAWYER_TRANSFORMER_CACHE_DIR` | `./data/model-cache` | Local cache directory for downloaded ONNX model/tokenizer |
| `GEMINI_API_KEY` / `RULESLAWYER_GEMINI_MODEL` | `disabled` / `gemini-embedding-001` | Google GenAI key and model (384 dims) |
| `OPENAI_API_KEY` | `disabled` | OpenAI key (uses `text-embedding-3-small`, 384 dims) |
| `JAVA_TOOL_OPTIONS` | *(container default: `-XX:MaxRAMPercentage=65.0 ...`)* | Heap and GC tuning for JVM containers |

### Running Tests

Integration and E2E tests spin up a `pgvector/pgvector:pg17` container automatically via Testcontainers ([`AbstractPostgresIntegrationTest`](src/test/java/io/github/apollo55/ruleslawyer/AbstractPostgresIntegrationTest.java)) using a fast deterministic test `EmbeddingModel` ([`TestEmbeddingConfig`](src/test/java/io/github/apollo55/ruleslawyer/TestEmbeddingConfig.java)).

- **With Docker:**

  ```bash
  ./mvnw test
  ```

- **With rootless Podman:**

  ```bash
  systemctl --user enable --now podman.socket
  DOCKER_HOST=unix:///run/user/$(id -u)/podman/podman.sock \
  TESTCONTAINERS_RYUK_DISABLED=true \
  ./mvnw test
  ```

---

## Further Documentation, License & Attribution

- [Architecture & Mermaid Diagrams (`docs/ARCHITECTURE.md`)](docs/ARCHITECTURE.md) – System architecture, ingestion pipelines, hybrid RRF SQL flow, database ER diagram, and complete REST & MCP specifications.
- [Podman Quadlet Setup (`deploy/quadlet/README.md`)](deploy/quadlet/README.md) – Rootless systemd container deployment for Linux VMs.
- [Roadmap & Backlog (`TODO.md`)](TODO.md) – Completed milestones and planned future upgrades (authentication, web UI, Foundry VTT module, cloud OCR, in-place Markdown re-indexing).
- [License (`LICENSE`)](LICENSE) – RulesLawyer source code is licensed under the **MIT License**.
- [Attribution Notice (`NOTICE.md`)](NOTICE.md) – Creative Commons Attribution 4.0 (CC-BY-4.0) notice for the included SRD 5.2.1 test material.
