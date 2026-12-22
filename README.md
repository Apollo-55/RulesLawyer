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

- **PDF & Direct Markdown Support:** Converts multi-column RPG PDFs via OpenDataLoader PDF, or skips PDF extraction entirely when you upload `.md` files or raw Markdown.
- **Cross-Language & Exact Search (`HYBRID`, `KEYWORD`, `SEMANTIC`):** Combines `simple` + per-rulebook PostgreSQL full-text search (configurable across all 29 built-in Snowball languages such as `english`, `german`, `french`, `spanish`, etc., via `RULESLAWYER_FTS_DEFAULT_LANGUAGE`, upload `language`, or `PATCH /api/rulebooks/{id}/language`) with 384-dimensional vector embeddings using Reciprocal Rank Fusion (RRF).
- **Flexible Embedding Providers:** Run 100% locally on CPU via ONNX (`transformers`), offload embeddings to **Google Gemini** or **OpenAI** to save RAM, or disable vectors (`none`) for keyword-only search — and re-embed existing books anytime without re-uploading PDFs.
- **MCP Server (`rules-lawyer`):** Exposes five ready-to-use tools (`list_rulebooks`, `search_rules`, `get_rulebook_toc`, `get_rulebook_section`, `get_rule_chunk`) over stateless HTTP/WebMVC for AI clients.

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

**From PDF:**

```bash
curl -X POST http://127.0.0.1:8080/api/rulebooks \
  -F "file=@src/test/resources/SRD_CC_v5.2.1.pdf" \
  -F "title=System Reference Document 5.2.1" \
  -F "gameSystem=D&D 5e (2024)" \
  -F "language=en"
```
*(The optional `language` parameter accepts PostgreSQL configuration names like `german`, ISO codes like `de`, BCP-47 tags like `de-DE`, or `simple`; omitting it uses `RULESLAWYER_FTS_DEFAULT_LANGUAGE`, defaulting to `english`. Existing books can be switched anytime via `PATCH /api/rulebooks/{rulebookId}/language?language=german`.)*

**Directly from a Markdown file (multipart or raw `text/markdown`):**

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

# Get Table of Contents (returns sectionId, level, title, sectionPath, startPage, endPage)
curl http://127.0.0.1:8080/api/rulebooks/1/toc

# Read a full chapter or section (?includeSubsections=true by default)
curl "http://127.0.0.1:8080/api/rulebooks/1/sections/42?includeSubsections=true"

# Read a specific chunk with surrounding context chunks (0..3)
curl "http://127.0.0.1:8080/api/rulebooks/1/chunks/105?context=1"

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
| `get_rulebook_toc` | Retrieve the section hierarchy (`sectionId`, `sectionPath`, page range) of a book. |
| `get_rulebook_section` | Read a full chapter/section by `sectionId` (with or without subsections). |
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

> **Production security note:** [`compose.yaml`](compose.yaml) and [`deploy/quadlet/`](deploy/quadlet/README.md) bind ports `8080` and `5432` to `127.0.0.1` by default. On a public VM, keep them bound to localhost and place an authenticated TLS reverse proxy (such as Caddy or Nginx) in front of `127.0.0.1:8080`.

---

## Technical Details

### Tech Stack

| Layer | Technology |
|---|---|
| Language & Framework | Java 21, Spring Boot 4.2.0, Spring AI 2.1.0 |
| Database & Migrations | PostgreSQL 17 (`docker.io/pgvector/pgvector:pg17`), `pgvector` (HNSW `vector_cosine_ops`, `vector(384)`), `tsvector` + GIN, `pg_trgm`, Flyway |
| PDF & Markdown | `opendataloader-pdf-core` 2.5.0, Apache PDFBox 3.0.3 |
| Embeddings | Spring AI Transformers ONNX, Google GenAI Embedding, OpenAI Embedding |
| API & MCP | Spring WebMVC (`50MB` multipart limit), Spring AI MCP Server WebMVC (`STATELESS`), Spring Boot Actuator (`health`, `info`) |
| Testing | JUnit 5, Testcontainers (`pgvector/pgvector:pg17`), MockMvc |

### Key Environment Variables

| Variable | Default | Description |
|---|---|---|
| `POSTGRES_HOST` / `POSTGRES_PORT` / `POSTGRES_DB` | `localhost` / `5432` / `ruleslawyer` | PostgreSQL connection target |
| `POSTGRES_USER` / `POSTGRES_PASSWORD` | `ruleslawyer` / `ruleslawyer` | PostgreSQL credentials |
| `RULESLAWYER_MARKDOWN_DIR` | `./data/markdown` | Directory where stored `.md` files are written |
| `RULESLAWYER_EMBEDDING_PROVIDER` | `transformers` | `transformers`, `google-genai`, `openai`, or `none` |
| `RULESLAWYER_EMBEDDING_BATCH_SIZE` | `64` | Chunks embedded per batch (use `8` to reduce local ONNX RAM spikes) |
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
- [Roadmap & Backlog (`TODO.md`)](TODO.md) – Completed milestones and planned future upgrades (Docling sidecar, cloud OCR, in-place Markdown re-indexing).
- [License (`LICENSE`)](LICENSE) – RulesLawyer source code is licensed under the **MIT License**.
- [Attribution Notice (`NOTICE.md`)](NOTICE.md) – Creative Commons Attribution 4.0 (CC-BY-4.0) notice for the included SRD 5.2.1 test material.
