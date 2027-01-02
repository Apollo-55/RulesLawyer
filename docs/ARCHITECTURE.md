# RulesLawyer – Architecture & Technical Design

RulesLawyer is a Spring Boot backend and Model Context Protocol (MCP) server for tabletop RPG rulebooks. Rulebooks are imported from PDF or Markdown, structured into chapters (`rulebook_sections`) and chunks (`rule_chunks`), stored in PostgreSQL with `pgvector` and full-text search (`tsvector`), and exposed to both REST clients and LLMs via five MCP tools.

---

## 1. System Architecture & Component Overview

The application follows a layered architecture with two entry points (REST via [`RulebookController`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/web/RulebookController.java) and MCP via [`RulebookMcpTools`](../src/main/java/io/github/apollo55/ruleslawyer/mcp/RulebookMcpTools.java)), both delegating to the central [`RulebookService`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/RulebookService.java).

```mermaid
flowchart TD
    REST["REST Clients (HTTP / curl / UI)"] --> CTRL["RulebookController (/api/rulebooks)"]
    MCP["MCP Clients / LLMs (Stateless WebMVC)"] --> TOOLS["RulebookMcpTools (5 MCP Tools)"]

    CTRL --> JOBS["ImportJobService (Bounded In-Memory Async Jobs)"]
    JOBS --> SVC
    CTRL --> SVC
    TOOLS --> SVC

    SVC --> EXT["DelegatingRulebookExtractor (NamedRulebookExtractor Registry)"]
    EXT --> ODL["OpenDataLoaderPdfExtractor (PDFBox + OpenDataLoader)"]
    EXT --> DOC["DoclingRulebookExtractor (async task API + fallback)"]
    EXT --> MIS["MistralOcrRulebookExtractor (AbstractCloudRulebookExtractor)"]
    DOC -. "fallback when enabled" .-> ODL
    MIS -. "fallback when enabled (default false)" .-> ODL
    SVC --> PARSER["MarkdownDocumentParser (Sections & Path Hierarchy)"]
    PARSER --> CHUNKER["TextChunker (Chunks max 900 chars)"]
    SVC --> STORE["MarkdownStorageService (Disk Storage)"]
    SVC --> EMB["ChunkEmbeddingService (Batch Embeddings)"]
    SVC --> SEARCH["RuleChunkSearchRepository (JdbcClient Hybrid SQL)"]

    SVC --> JPA["JPA Repositories (Rulebook / Section / Chunk)"]
    EMB --> PROV["Spring AI EmbeddingModel (transformers / google-genai / openai)"]

    JPA --> PG["PostgreSQL 17 (pgvector + tsvector + Flyway)"]
    SEARCH --> PG
    STORE --> DISK["Filesystem (./data/markdown)"]
```

### Core Components

| Component | Responsibility | Source File |
|---|---|---|
| `RulebookController` | REST endpoints for sync/async upload, job polling, search, navigation, Markdown export, deletion, and re-embedding | [`RulebookController.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/web/RulebookController.java) |
| `ImportJobService` | Bounded in-memory async import job manager (`ConcurrentHashMap`, retains up to 100 most recent finished jobs, never evicts active jobs) with daemon executor (`ruleslawyer.import-jobs.max-concurrency`) | [`ImportJobService.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/ImportJobService.java) |
| `RulebookMcpTools` & `McpToolConfig` | Registers the 5 `@Tool` methods via `MethodToolCallbackProvider` | [`RulebookMcpTools.java`](../src/main/java/io/github/apollo55/ruleslawyer/mcp/RulebookMcpTools.java) |
| `RulebookService` | Central business logic for two-phase persist-before-embed import, search, TOC/section/chunk retrieval, and safe re-embedding (uses `TransactionTemplate` for short commit phases so PDF extraction and embedding calls never hold DB connections) | [`RulebookService.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/RulebookService.java) |
| `DelegatingRulebookExtractor` | `@Primary` `RulebookExtractor` auto-discovering all `NamedRulebookExtractor` beans and routing extraction + fail-fast `validateOptions(...)` by per-request `ExtractionOptions` or `PdfExtractorProperties` | [`DelegatingRulebookExtractor.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/DelegatingRulebookExtractor.java) |
| `NamedRulebookExtractor` | Plugin interface extending `RulebookExtractor` with `extractorId()` and `validateConfiguration()` for zero-touch backend registration | [`NamedRulebookExtractor.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/NamedRulebookExtractor.java) |
| `AbstractCloudRulebookExtractor` | Reusable base class for managed cloud PDF-to-Markdown APIs handling API-key validation, PDF splitting (`PdfChunkSplitter`), retry/backoff (`CloudApiRetrySupport`), Markdown cleanup (`MarkdownExtractorSupport`), and optional fallback | [`AbstractCloudRulebookExtractor.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/AbstractCloudRulebookExtractor.java) |
| `OpenDataLoaderPdfExtractor` | Embedded `NamedRulebookExtractor`; validates `%PDF-` header and PDFBox page count, applies `useStructTree`/`readingOrder`/`includeHeaderFooter`/`threads` layout options, and extracts Markdown | [`OpenDataLoaderPdfExtractor.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/OpenDataLoaderPdfExtractor.java) |
| `DoclingRulebookExtractor` | External `NamedRulebookExtractor` calling `docling-serve`'s async task API (`POST /v1/convert/file/async`, `GET /v1/status/poll/{task_id}`, `GET /v1/result/{task_id}`), rewriting page-break placeholders into `<!-- page: N -->` markers, with optional automatic fallback to OpenDataLoader | [`DoclingRulebookExtractor.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/DoclingRulebookExtractor.java) |
| `MistralOcrRulebookExtractor` | Cloud `NamedRulebookExtractor` using Mistral's Files API (`POST /v1/files`, `purpose=ocr`), OCR endpoint (`POST /v1/ocr`), inline table substitution, and best-effort `DELETE /v1/files/{id}` cleanup | [`MistralOcrRulebookExtractor.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/MistralOcrRulebookExtractor.java) |
| `PdfExtractorProperties` | `@ConfigurationProperties("ruleslawyer.pdf")` holding extractor, OpenDataLoader layout, Docling-Serve, shared cloud retry (`cloud.*`), and Mistral OCR (`mistral.*`) settings | [`PdfExtractorProperties.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/PdfExtractorProperties.java) |
| `MarkdownDocumentParser` | Parses `#` headings (aligning preamble level with the first explicit heading and keeping colon-labels / key-value lines inline as bold text), fenced code blocks, and page markers into sections and builds `sectionPath` | [`MarkdownDocumentParser.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/MarkdownDocumentParser.java) |
| `TextChunker` | Splits blocks into page-annotated chunks up to `DEFAULT_MAX_CHARS = 900` | [`TextChunker.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/TextChunker.java) |
| `MarkdownStorageService` | Writes and reads full `.md` files under `ruleslawyer.storage.markdown-dir` (`./data/markdown`) | [`MarkdownStorageService.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/MarkdownStorageService.java) |
| `ChunkEmbeddingService` | Generates 384-dimensional vectors in batches (including E5 prefix handling), with rate-limit retry/backoff (`retryDelay` parsing) and optional inter-batch delay | [`ChunkEmbeddingService.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/ChunkEmbeddingService.java) |
| `RuleChunkSearchRepository` | Native PostgreSQL CTE search (`JdbcClient`) supporting `HYBRID`, `KEYWORD`, and `SEMANTIC` | [`RuleChunkSearchRepository.java`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/repository/RuleChunkSearchRepository.java) |

---

## 2. Import Pipeline: PDF vs. Direct Markdown

`RulebookController` supports two ingestion paths under `POST /api/rulebooks`: uploading a PDF file (`multipart/form-data`), or directly uploading Markdown (as a `.md`/`.markdown` multipart file or as a raw `Content-Type: text/markdown` / `text/x-markdown` request body). Direct Markdown uploads skip PDF extraction completely.

```mermaid
flowchart LR
    REQ["POST /api/rulebooks"] --> CHECK{"File Format / Content-Type"}

    CHECK -- "PDF (.pdf / application/pdf)" --> PDF["DelegatingRulebookExtractor (OpenDataLoader or Docling-Serve + fallback)"]
    PDF -- "Markdown with page-N markers" --> PARSE["MarkdownDocumentParser (Headings, Fences, Page Markers)"]

    CHECK -- "Markdown (.md / text/markdown)" --> MDIN["UTF-8 Validation (skips PDF extraction)"]
    MDIN --> PARSE

    PARSE --> CHUNK["TextChunker (PagedChunk, max 900 chars)"]
    CHUNK --> P1["Phase 1 Short Tx: save Rulebook + Sections + Markdown + Chunks"]
    P1 -- "commit (durable)" --> EMBCHK{"ChunkEmbeddingService enabled?"}
    P1 -. "Phase 1 error only" .-> COMP["Delete Markdown file + rollback"]

    EMBCHK -- "Yes" --> EMB["Phase 2 (no DB tx): embedChunks (retries/backoff)"]
    EMB -- "OK" --> VEC["Phase 2 Short Tx: updateEmbeddings + set embedding_model"]
    EMB -. "error" .-> KEEP["Keep Phase 1 data & file; throw retry hint"]
    VEC --> RESP["RulebookSummary (HTTP 201)"]

    EMBCHK -- "No (provider=none)" --> RESP
```

### Processing Details

- **PDF Extraction (`DelegatingRulebookExtractor`, `OpenDataLoaderPdfExtractor`, `DoclingRulebookExtractor`, `MistralOcrRulebookExtractor`):**
  - All backends share header and page-count validation (`OpenDataLoaderPdfExtractor.validatePdfAndCountPages`: non-empty bytes, `%PDF-` header within the first 1024 bytes, Apache PDFBox `Loader.loadPDF`).
  - `DelegatingRulebookExtractor` (`@Primary`) auto-discovers every `NamedRulebookExtractor` Spring bean into an immutable registry map, resolves the backend from optional per-request `ExtractionOptions(extractor, readingOrder, useStructTree)` or `ruleslawyer.pdf.extractor` (`opendataloader`, `docling`, `mistral-ocr`, or any future plugin bean), rejects invalid IDs with `IllegalArgumentException` (`400 Bad Request`), and invokes `validateConfiguration()` fail-fast (e.g. missing `MISTRAL_API_KEY` → `400 Bad Request`).
  - **`OpenDataLoaderPdfExtractor` (default):** Invokes `OpenDataLoaderPDF.processFile(...)` with `IMAGE_OUTPUT_OFF`, page separator ``\n\n<!-- page: %page-number% -->\n\n``, and configurable `useStructTree`, `readingOrder` (`xycut` or `off`), `includeHeaderFooter`, and `threads`.
  - **`DoclingRulebookExtractor` (optional sidecar):** Submits multipart `POST {doclingUrl}/v1/convert/file/async` (`files`, `to_formats=md`, `do_ocr`, `md_page_break_placeholder`), long-polls `GET /v1/status/poll/{task_id}?wait=5` until a terminal status or the overall `docling-timeout-seconds` deadline (avoiding `DOCLING_SERVE_MAX_SYNC_WAIT=120` timeouts on large PDFs), and fetches `GET /v1/result/{task_id}`. Sanitizes literal `\\t`/real `\t` artifacts outside fenced code blocks via `MarkdownExtractorSupport` and rewrites page-break placeholders into sequential ``\n\n<!-- page: N -->\n\n`` markers (always prepending page 1). On connection error, timeout, non-2xx HTTP, failed task status, or missing `document.md_content`, logs a warning and falls back to `OpenDataLoaderPdfExtractor` when `docling-fallback-to-open-data-loader=true` (otherwise throws `InvalidPdfException`).
  - **`MistralOcrRulebookExtractor` (optional cloud API):** Extends `AbstractCloudRulebookExtractor`. Automatically splits PDFs exceeding `max-chunk-bytes` (40 MiB default) or `max-pages-per-chunk` (500 default) via `PdfChunkSplitter`, uploads each chunk via `POST /v1/files` (`purpose=ocr`) to avoid Base64 heap spikes, executes `POST /v1/ocr` with `CloudApiRetrySupport` (`HTTP 429`/`502`/`503`/`504` and network retries respecting `Retry-After`), inlines separate `tables[]` placeholders, strips local image links (`![img-0.jpeg](img-0.jpeg)`), assembles global ``<!-- page: N -->`` markers, and deletes temporary remote files in a `finally` block (`DELETE /v1/files/{id}`). Fallback to OpenDataLoader defaults to `false` so scanned PDFs never silently lose OCR quality. Note: using cloud OCR sends PDF content to an external API — review privacy/licensing constraints for copyrighted rulebooks.
  - **Adding another cloud provider (e.g., LlamaParse, Datalab/Marker):** Create a single `@Service` class extending `AbstractCloudRulebookExtractor`, implement `extractorId()` + `extractChunk(...)`, and bind its properties in `PdfExtractorProperties` / `application.yaml` — no changes to `DelegatingRulebookExtractor`, `ImportJobService`, or `RulebookController` are required.
  - **Optional `docling-serve` sidecar:** Defined in [`compose.yaml`](../compose.yaml) under `profiles: ["docling"]` (`quay.io/docling-project/docling-serve-cpu:latest`, `mem_limit: 4096m`, `DOCLING_SERVE_IDLE_UNLOAD_SECONDS: "300"`, persistent `ruleslawyer_docling_cache` volume, `/health` healthcheck).

### PDF Extractor Configuration (`ruleslawyer.pdf.*`)

Configured via [`PdfExtractorProperties`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/PdfExtractorProperties.java) and [`application.yaml`](../src/main/resources/application.yaml):

| Property | Env Variable | Default | Description |
|---|---|---|---|
| `ruleslawyer.pdf.extractor` | `RULESLAWYER_PDF_EXTRACTOR` | `opendataloader` | Active extractor backend (`opendataloader`, `docling`, or `mistral-ocr`) |
| `ruleslawyer.pdf.use-struct-tree` | `RULESLAWYER_PDF_USE_STRUCT_TREE` | `true` | Whether OpenDataLoader uses the PDF structure tree when present |
| `ruleslawyer.pdf.reading-order` | `RULESLAWYER_PDF_READING_ORDER` | `xycut` | OpenDataLoader reading order (`xycut` or `off`) |
| `ruleslawyer.pdf.include-header-footer` | `RULESLAWYER_PDF_INCLUDE_HEADER_FOOTER` | `false` | Whether OpenDataLoader includes detected page headers and footers |
| `ruleslawyer.pdf.threads` | `RULESLAWYER_PDF_THREADS` | `1` | Worker thread count passed to OpenDataLoader |
| `ruleslawyer.pdf.docling-url` | `RULESLAWYER_PDF_DOCLING_URL` | `http://localhost:5001` | Base URL of the `docling-serve` instance |
| `ruleslawyer.pdf.docling-timeout-seconds` | `RULESLAWYER_PDF_DOCLING_TIMEOUT_SECONDS` | `3600` | Overall deadline (in seconds) for submitting and polling a Docling-Serve async conversion task |
| `ruleslawyer.pdf.docling-fallback-to-open-data-loader` | `RULESLAWYER_PDF_DOCLING_FALLBACK_TO_OPEN_DATA_LOADER` | `true` | Automatically fall back to OpenDataLoader if Docling-Serve fails |
| `ruleslawyer.pdf.docling-do-ocr` | `RULESLAWYER_PDF_DOCLING_DO_OCR` | `false` | Enable OCR inside Docling-Serve |
| `ruleslawyer.pdf.docling-page-break-placeholder` | `RULESLAWYER_PDF_DOCLING_PAGE_BREAK_PLACEHOLDER` | `<!-- ruleslawyer-page-break -->` | Placeholder rewritten to sequential `<!-- page: N -->` markers |
| `ruleslawyer.pdf.cloud.max-retries` | `RULESLAWYER_PDF_CLOUD_MAX_RETRIES` | `4` | Max retry attempts for cloud PDF APIs on HTTP `429`/`502`/`503`/`504` and network errors |
| `ruleslawyer.pdf.cloud.initial-retry-delay-ms` | `RULESLAWYER_PDF_CLOUD_INITIAL_RETRY_DELAY_MS` | `1000` | Initial exponential backoff delay (ms) when no `Retry-After` header is present |
| `ruleslawyer.pdf.cloud.max-retry-delay-ms` | `RULESLAWYER_PDF_CLOUD_MAX_RETRY_DELAY_MS` | `30000` | Upper cap (ms) for `Retry-After` hints and exponential backoff |
| `ruleslawyer.pdf.mistral.api-key` | `MISTRAL_API_KEY` | `disabled` | Mistral API key for the `mistral-ocr` extractor |
| `ruleslawyer.pdf.mistral.base-url` | `RULESLAWYER_PDF_MISTRAL_BASE_URL` | `https://api.mistral.ai` | Base URL of the Mistral OCR API |
| `ruleslawyer.pdf.mistral.model` | `RULESLAWYER_PDF_MISTRAL_MODEL` | `mistral-ocr-latest` | Mistral OCR model identifier |
| `ruleslawyer.pdf.mistral.timeout-seconds` | `RULESLAWYER_PDF_MISTRAL_TIMEOUT_SECONDS` | `600` | Overall deadline (seconds) for upload, retries, and OCR |
| `ruleslawyer.pdf.mistral.max-chunk-bytes` | `RULESLAWYER_PDF_MISTRAL_MAX_CHUNK_BYTES` | `41943040` | Split threshold in bytes (40 MiB, below Mistral's 50 MB limit) |
| `ruleslawyer.pdf.mistral.max-pages-per-chunk` | `RULESLAWYER_PDF_MISTRAL_MAX_PAGES_PER_CHUNK` | `500` | Max pages per Mistral OCR request chunk |
| `ruleslawyer.pdf.mistral.delete-uploaded-file` | `RULESLAWYER_PDF_MISTRAL_DELETE_UPLOADED_FILE` | `true` | Delete temporary uploaded PDF from Mistral after OCR finishes |
| `ruleslawyer.pdf.mistral.fallback-to-open-data-loader` | `RULESLAWYER_PDF_MISTRAL_FALLBACK_TO_OPEN_DATA_LOADER` | `false` | Optional fallback to OpenDataLoader on runtime Mistral OCR failures |

### Async Upload Jobs (`ImportJobService`)

Both `POST /api/rulebooks` endpoints support asynchronous ingestion to avoid HTTP timeouts on large PDFs or slow embedding batches: **PDF uploads default to `async=true`** (`202 Accepted`; pass `?async=false` for synchronous `201 Created`), while **Markdown uploads default to `async=false`** (`201 Created`; pass `?async=true` to enqueue).

- **Fail-fast validation:** `title`, `gameSystem`, payload bytes/content (valid `%PDF-` / PDFBox parse & page count for PDFs, no NUL byte for Markdown), `language`, and PDF extraction options (`extractor`, `readingOrder`) are validated synchronously before enqueuing, returning `400 Bad Request` immediately on invalid requests.
- **Response & polling:** Async requests return `202 Accepted` with `Location: /api/rulebooks/jobs/{jobId}` and an [`ImportJobResponse`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/dto/ImportJobResponse.java) (`jobId`, `status`, `title`, `gameSystem`, `language`, `rulebookId`, `rulebook`, `errorMessage`, `createdAt`, `startedAt`, `completedAt`).
- **Status lifecycle ([`ImportJobStatus`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/dto/ImportJobStatus.java)):** `QUEUED` → `EXTRACTING` (PDF only) → `PARSING` → `EMBEDDING` (when embeddings are enabled) → `COMPLETED` (with `rulebookId` & `RulebookSummary`) or `FAILED` (with safe `errorMessage`).
- **Concurrency & retention:** Runs on a bounded daemon thread pool (`ruleslawyer.import-jobs.max-concurrency` / `RULESLAWYER_IMPORT_JOBS_MAX_CONCURRENCY`, default `1`). Keeps up to 100 most recent terminal jobs in memory without ever evicting active jobs.
- **Direct Markdown (`importMarkdownRulebook`):** Validates strict UTF-8 decoding (for multipart uploads via `decodeUtf8Strict`) and rejects binary null bytes (`\0`). If ``<!-- page: N -->`` markers are already present in the Markdown, `MarkdownDocumentParser` preserves page numbers; otherwise `page_count` defaults to `0` (or the highest observed marker).
- **Structuring & Chunking:** `MarkdownDocumentParser` maintains a heading stack to construct `section_path` (e.g., `Combat > Actions in Combat > Grapple`, truncated to 1000 characters). Text before the first heading is titled `"Introduction"` (or the document fallback `title` when no headings exist). `TextChunker` splits oversized blocks (> 900 chars) at sentence boundaries, or line-by-line for tables (`|`) and fenced code blocks (```` ``` ````, `~~~`).
- **Disk Persistence (`MarkdownStorageService`):** Stores the full Markdown document as `<rulebookId>-<slug>.md` in `ruleslawyer.storage.markdown-dir` (default `./data/markdown`) with path-traversal protection (`resolveSafe`).
- **Two-Phase Persist-Before-Embed (`RulebookService`):** Extraction, parsing, and embedding API calls never execute inside a database transaction (`TransactionTemplate` wraps only the short DB write phases):
  - **Phase 1 (short commit):** Persists `rulebooks` (`embedding_model = null`), `rulebook_sections`, the `.md` file on disk, and `rule_chunks` (trigger-updating `search_vector`), then commits. Compensating file deletion (`deleteIfExists`) runs only if Phase 1 itself throws.
  - **Phase 2 (outside DB tx → short commit):** Emits `ImportJobStatus.EMBEDDING`, invokes `ChunkEmbeddingService.embedChunks(...)` outside any transaction (so rate-limit retries never hold a DB connection), and then writes vectors + `embedding_model` in a second short transaction. If Phase 2 fails, Phase 1 data and the Markdown file remain intact and searchable via `KEYWORD` mode; a warning is logged and a `RuntimeException` is thrown with `"Rulebook <id> saved without embeddings (retry via POST /api/rulebooks/<id>/re-embed): <cause>"`.

---

## 3. Hybrid Search & RRF Ranking

Search in [`RuleChunkSearchRepository`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/repository/RuleChunkSearchRepository.java) runs as a single PostgreSQL CTE query (`SEARCH_SQL`) combining lexical precision (`tsvector` + `ILIKE` fallback) and semantic similarity (`pgvector` HNSW cosine distance) via **Reciprocal Rank Fusion (RRF)**.

```mermaid
flowchart TD
    IN["RulebookService.searchRules (query, rulebookId, page, maxResults, mode)"] --> MODE{"SearchMode?"}

    MODE -- "SEMANTIC & provider=none" --> ERR["IllegalStateException (HTTP 400)"]
    MODE -- "HYBRID & provider=none" --> FALLBACK["Fallback to KEYWORD"]
    MODE -- "KEYWORD" --> KWQ["FTS Branch (no query embedding)"]
    FALLBACK --> KWQ

    MODE -- "HYBRID (Embedding active)" --> QEMB["ChunkEmbeddingService.embedQuery (query: prefix for E5)"]
    MODE -- "SEMANTIC (Embedding active)" --> QEMB

    QEMB --> VECQ["Vector Branch (pgvector HNSW <=> cosine distance)"]
    QEMB -. "parallel in HYBRID" .-> KWQ

    KWQ --> FTS{"fts_matches (tsvector simple + per-book language)?"}
    FTS -- "Matches found" --> KWRANK["keyword_ranked (ts_rank_cd + title/path boost, kw_rank)"]
    FTS -- "No matches" --> ILIKE["ilike_matches fallback (ILIKE on content, title, path)"]
    ILIKE --> KWRANK

    VECQ --> VECRANK["vector_ranked (vec_score = 1 - distance, vec_rank)"]

    KWRANK --> JOIN["FULL OUTER JOIN combined"]
    VECRANK --> JOIN

    JOIN --> SCORE{"Score calculation by mode"}
    SCORE -- "KEYWORD" --> SKW["score = fts_score"]
    SCORE -- "SEMANTIC" --> SSEM["score = vec_score"]
    SCORE -- "HYBRID" --> SRRF["RRF = ftsWeight/(k+kw_rank) + vectorWeight/(k+vec_rank) + Title/Path Boost"]

    SKW --> PAGE["Sort (score DESC) + Slice Pagination (limit = size + 1)"]
    SSEM --> PAGE
    SRRF --> PAGE
    PAGE --> OUT["RuleSearchResponse (hits, hasMore)"]
```

### Search Configuration & Ranking Formula (`ruleslawyer.search.*`)

Configured via [`SearchProperties`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/SearchProperties.java) and [`application.yaml`](../src/main/resources/application.yaml):

| Property | Default | Description |
|---|---|---|
| `ruleslawyer.search.rrf-k` | `60` | Smoothing constant `k` in the RRF denominator (`k + rank`) |
| `ruleslawyer.search.fts-weight` | `1.0` | Weight applied to the full-text rank (`kw_rank`) in `HYBRID` mode |
| `ruleslawyer.search.vector-weight` | `1.2` | Weight applied to the vector rank (`vec_rank`) in `HYBRID` mode |
| `ruleslawyer.search.candidate-limit` | `60` | Maximum candidates per branch (`Math.max(candidateLimit, offset + size + 1)`) |
| `ruleslawyer.search.default-fts-language` | `english` | Default PostgreSQL FTS language (`RULESLAWYER_FTS_DEFAULT_LANGUAGE`) when importing a rulebook without an explicit `language` |

- **Per-Rulebook Multilingual FTS (`simple` + configured language):** Each rulebook stores its PostgreSQL FTS configuration in `rulebooks.language` (and copies it to `rule_chunks.fts_language`). A database trigger (`trg_rule_chunks_search_vector`) maintains `search_vector` using `simple` (exact RPG terms, dice expressions like `1d6`/`2W6+4`, spell names, numbers) plus the rulebook's validated [`FtsLanguage`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/FtsLanguage.java) dictionary (all 29 built-in PostgreSQL Snowball dictionaries, including `english`, `german`, `french`, `spanish`, etc.) with weights `A` (`section_title`), `B` (`section_path`), and `C` (`content`). Queries build GIN-index-friendly predicates scoped to each chunk's `fts_language`, preventing cross-language stopword collisions (e.g., German `"die"` never suppresses English `"roll a die"`).
- **Title/Path Boost:** In `fts_matches`, matches with `section_title ILIKE` receive `+0.5` and `section_path ILIKE` receive `+0.25`. In `HYBRID` RRF scoring, an additional boost of `+0.005` (`section_title ILIKE`) or `+0.0025` (`section_path ILIKE`) is added.
- **Slice Pagination without `COUNT(*)`:** Queries fetch `limit = safeSize + 1` rows (default `safeSize = 10`, clamped to `1..25`); if more than `safeSize` rows return, `hasMore = true` is set and results are trimmed to `safeSize`.

---

## 4. Database Schema (ER Diagram)

The schema is managed by Flyway ([`V1__init_schema.sql`](../src/main/resources/db/migration/V1__init_schema.sql)) and verified on startup via `spring.jpa.hibernate.ddl-auto: validate`. Required PostgreSQL extensions are `vector` (`pgvector`) and `pg_trgm`.

```mermaid
erDiagram
    rulebooks ||--o{ rulebook_sections : "contains (ON DELETE CASCADE)"
    rulebooks ||--o{ rule_chunks : "owns (ON DELETE CASCADE)"
    rulebook_sections |o--o{ rule_chunks : "groups (ON DELETE SET NULL)"

    rulebooks {
        bigint id PK
        varchar title
        varchar game_system
        varchar language "FTS regconfig, default english"
        integer page_count
        varchar markdown_file
        varchar embedding_model
        timestamptz created_at
    }

    rulebook_sections {
        bigint id PK
        bigint rulebook_id FK
        integer section_index
        integer heading_level
        varchar title
        varchar section_path
        integer start_page
        integer end_page
    }

    rule_chunks {
        bigint id PK
        bigint rulebook_id FK
        bigint section_id FK
        integer page_number
        integer chunk_index
        varchar section_title
        varchar section_path
        text content
        varchar fts_language "FTS regconfig, default english"
        tsvector search_vector "Trigger-maintained, GIN index"
        vector embedding "vector(384), HNSW index"
    }
```

### Exact Column Types, Constraints & Indexes

- **`rulebooks`:** `id` (`BIGINT IDENTITY PK`), `title` (`VARCHAR(255) NOT NULL`), `game_system` (`VARCHAR(255) NOT NULL`), `language` (`VARCHAR(32) NOT NULL DEFAULT 'english'`), `page_count` (`INTEGER NOT NULL`), `markdown_file` (`VARCHAR(500)`), `embedding_model` (`VARCHAR(200)`), `created_at` (`TIMESTAMPTZ NOT NULL`).
- **`rulebook_sections`:** `id` (`BIGINT IDENTITY PK`), `rulebook_id` (`BIGINT NOT NULL REFERENCES rulebooks(id) ON DELETE CASCADE`), `section_index` (`INTEGER NOT NULL`), `heading_level` (`INTEGER NOT NULL`), `title` (`VARCHAR(500) NOT NULL`), `section_path` (`VARCHAR(1000) NOT NULL`), `start_page` (`INTEGER`), `end_page` (`INTEGER`).
- **`rule_chunks`:** `id` (`BIGINT IDENTITY PK`), `rulebook_id` (`BIGINT NOT NULL REFERENCES rulebooks(id) ON DELETE CASCADE`), `section_id` (`BIGINT REFERENCES rulebook_sections(id) ON DELETE SET NULL`), `page_number` (`INTEGER`), `chunk_index` (`INTEGER NOT NULL`), `section_title` (`VARCHAR(500)`), `section_path` (`VARCHAR(1000)`), `content` (`TEXT NOT NULL`), `fts_language` (`VARCHAR(32) NOT NULL DEFAULT 'english'`), `search_vector` (`tsvector NOT NULL`, maintained by trigger `trg_rule_chunks_search_vector`), `embedding` (`vector(384)`).
- **Indexes:**
  - `idx_rulebook_sections_rulebook_id` (B-Tree on `rulebook_sections(rulebook_id)`)
  - `idx_rule_chunks_rulebook_id` (B-Tree on `rule_chunks(rulebook_id)`)
  - `idx_rule_chunks_section_id` (B-Tree on `rule_chunks(section_id)`)
  - `idx_rule_chunks_rulebook_chunk_idx` (B-Tree on `rule_chunks(rulebook_id, chunk_index)`)
  - `idx_rule_chunks_search_vector` (`USING GIN (search_vector)`)
  - `idx_rule_chunks_embedding_hnsw` (`USING hnsw (embedding vector_cosine_ops)`)

---

## 5. Configurable Embedding Providers & Re-Embed Flow

All embedding providers are standardized to **384 dimensions** (`ruleslawyer.embedding.dimensions: 384`), allowing seamless switching between the local ONNX runtime and cloud embedding APIs without altering the database schema (`vector(384)`) or HNSW index. Provider selection is controlled via `RULESLAWYER_EMBEDDING_PROVIDER` (`spring.ai.model.embedding` / `spring.ai.model.embedding.text`).

```mermaid
flowchart LR
    ENV["ENV: RULESLAWYER_EMBEDDING_PROVIDER"] --> P1["transformers (Default: ONNX Xenova/multilingual-e5-small)"]
    ENV --> P2["google-genai (gemini-embedding-001)"]
    ENV --> P3["openai (text-embedding-3-small)"]
    ENV --> P4["none (Embeddings disabled)"]

    P1 --> CES["ChunkEmbeddingService (384 dims, batch size 64)"]
    P2 --> CES
    P3 --> CES
    P4 -. "isEnabled() = false" .-> NOEMB["Import without vectors (HYBRID uses KEYWORD)"]

    CES --> DB["PostgreSQL rule_chunks.embedding (vector 384)"]

    SWITCH["Runtime provider switch / retry"] --> RE["POST /api/rulebooks/re-embed (or /:rulebookId/re-embed)"]
    RE --> FETCH["Short Tx: read chunk inputs"]
    FETCH --> CES2["No DB Tx: embedChunks (retries/backoff)"]
    CES2 -- "OK" --> SWAP["Short Tx: clearEmbeddings + updateEmbeddings + set embedding_model"]
    CES2 -. "error" .-> SAFE["Existing vectors preserved"]
```

### Provider Configuration ([`application.yaml`](../src/main/resources/application.yaml) & [`EmbeddingProperties`](../src/main/java/io/github/apollo55/ruleslawyer/rulebook/service/EmbeddingProperties.java))

| Provider Value | Model | Dimensions | Notes & Environment Variables |
|---|---|---|---|
| `transformers` *(Default)* | `Xenova/multilingual-e5-small` | `384` | Local ONNX runtime; cached at `RULESLAWYER_TRANSFORMER_CACHE_DIR` (default `./data/model-cache`). `ChunkEmbeddingService` automatically prepends `"query: "` / `"passage: "` for E5 models and formats chunks as `Section: <sectionPath>\n\n<content>`. |
| `google-genai` | `gemini-embedding-001` | `384` | Requires `GEMINI_API_KEY` or `GOOGLE_API_KEY`. Configured via `spring.ai.google.genai.embedding.text.options`. |
| `openai` | `text-embedding-3-small` | `384` | Requires `OPENAI_API_KEY`. Configured via `spring.ai.openai.embedding.options`. |
| `none` | – | – | Disables the `EmbeddingModel` bean. Imports store chunks without vectors (`embedding_model = null`); `HYBRID` falls back to `KEYWORD`; `SEMANTIC` and `re-embed` return `400 Bad Request`. |

Additional properties under `ruleslawyer.embedding.*` ([`application.yaml`](../src/main/resources/application.yaml)):

| Property | Env Variable | Default | Description |
|---|---|---|---|
| `dimensions` | – | `384` | Expected vector dimensionality across all providers |
| `batch-size` | `RULESLAWYER_EMBEDDING_BATCH_SIZE` | `64` | Chunks embedded per provider request |
| `max-retries` | `RULESLAWYER_EMBEDDING_MAX_RETRIES` | `6` | Max retries per batch on HTTP 429 / rate-limit errors |
| `initial-retry-delay-ms` | `RULESLAWYER_EMBEDDING_INITIAL_RETRY_DELAY_MS` | `2000` | Initial exponential backoff delay when no `retryDelay` hint is returned |
| `max-retry-delay-ms` | `RULESLAWYER_EMBEDDING_MAX_RETRY_DELAY_MS` | `60000` | Upper cap for parsed `retryDelay` hints and exponential backoff |
| `batch-delay-ms` | `RULESLAWYER_EMBEDDING_BATCH_DELAY_MS` | `0` | Optional pause between consecutive batches to avoid rate limits |

Optional `query-prefix` / `document-prefix` overrides are also supported.

During `re-embed`, new vectors are computed outside any database transaction *before* `clearEmbeddings` and `updateEmbeddings` execute in a short write transaction, ensuring a failed re-embed neither holds a connection during API calls nor wipes existing vectors.

---

## 6. REST API & MCP Tool Overview

RulesLawyer exposes identical read and search capabilities over both HTTP/JSON and the Model Context Protocol (`spring.ai.mcp.server.protocol: STATELESS`, server name `rules-lawyer`). Mutating operations (import, re-embed, delete) are available exclusively via the REST API.

```mermaid
flowchart LR
    REST["REST (/api/rulebooks)"] --> R1["POST / (PDF or Markdown Import)"]
    REST --> R2["GET / & GET /search (List & Hybrid Search)"]
    REST --> R3["GET /:id/toc, /sections/:sectionId, /chunks/:chunkId, /markdown"]
    REST --> R4["POST /re-embed & POST /:id/re-embed"]
    REST --> R5["DELETE /:id"]

    MCP["MCP Server (rules-lawyer, STATELESS)"] --> M1["list_rulebooks"]
    MCP --> M2["search_rules"]
    MCP --> M3["get_rulebook_toc"]
    MCP --> M4["get_rulebook_section"]
    MCP --> M5["get_rule_chunk"]

    R1 --> SVC["RulebookService"]
    R2 --> SVC
    R3 --> SVC
    R4 --> SVC
    R5 --> SVC
    M1 --> SVC
    M2 --> SVC
    M3 --> SVC
    M4 --> SVC
    M5 --> SVC
```

### All REST Endpoints (`RulebookController` & Actuator)

| Method & Path | Content-Type / Parameters | Response & Status | Description |
|---|---|---|---|
| `POST /api/rulebooks` | `multipart/form-data`: `file` (PDF or `.md`/`.markdown`), `title`, `gameSystem`, `language` *(opt.)*, `extractor` *(opt., `opendataloader\|docling\|mistral-ocr`)*, `readingOrder` *(opt., `xycut\|off`)*, `useStructTree` *(opt., bool)*, `async` *(opt., default `true` for PDF, `false` for Markdown)* | `202 Accepted` (`ImportJobResponse` + `Location`) or `201 Created` (`RulebookSummary`) | Imports a PDF (async by default via `DelegatingRulebookExtractor`) or Markdown file (sync by default). |
| `POST /api/rulebooks` | `text/markdown` or `text/x-markdown`: query `title`, `gameSystem`, `language` *(opt.)*, `async` *(opt., default `false`)*; body: Markdown text | `201 Created` (`RulebookSummary`) or `202 Accepted` (`ImportJobResponse` + `Location`) | Direct Markdown import without multipart wrapping, synchronously or asynchronously. |
| `GET /api/rulebooks/jobs` | – | `200 OK` (`List<ImportJobResponse>`) | Lists tracked async import jobs ordered by `createdAt` descending. |
| `GET /api/rulebooks/jobs/{jobId}` | Path `jobId` (`UUID`) | `200 OK` (`ImportJobResponse`) or `404 Not Found` | Polls status and final result (or safe error message) of an async import job. |
| `GET /api/rulebooks` | Query `gameSystem` *(optional)* | `200 OK` (`List<RulebookSummary>`) | Lists all rulebooks or filters case-insensitively by `gameSystem`. |
| `GET /api/rulebooks/search` | Query `query` *(required)*, `rulebookId` *(opt.)*, `page` *(opt., 0)*, `maxResults` *(opt., 10, max 25)*, `mode` *(opt., `HYBRID\|KEYWORD\|SEMANTIC`)* | `200 OK` (`RuleSearchResponse`) | Searches rulebooks using the selected search mode, returning `score` and `hasMore`. |
| `PATCH /api/rulebooks/{rulebookId}/language` | Path `rulebookId`, query `language` *(required)* | `200 OK` (`RulebookSummary`) | Updates a rulebook's FTS language and re-indexes its chunks via the database trigger. |
| `POST /api/rulebooks/{rulebookId}/re-embed` | Path `rulebookId` | `200 OK` (`ReembedResult`) | Re-computes embeddings for one rulebook using the active embedding provider. |
| `POST /api/rulebooks/re-embed` | – | `200 OK` (`List<ReembedResult>`) | Re-computes embeddings for all stored rulebooks. |
| `GET /api/rulebooks/{rulebookId}/markdown` | Path `rulebookId`, query `download` *(opt., default `false`)* | `200 OK` (`text/markdown;charset=UTF-8`) | Returns the stored Markdown file (or as an attachment when `download=true`). |
| `GET /api/rulebooks/{rulebookId}/toc` | Path `rulebookId`, query `query` *(opt.)*, `maxDepth` *(opt.)*, `limit` *(opt., 100, max 500)*, `offset` *(opt., 0)* | `200 OK` (`RulebookTocResponse`) | Returns a filtered and bounded table of contents (`totalEntries`, `truncated`, `entries`). |
| `GET /api/rulebooks/{rulebookId}/sections/{sectionId}` | Path `rulebookId`, `sectionId`, query `includeSubsections` *(opt., default `true`)*, `maxChars` *(opt., 12000, max 50000)*, `offsetChunks` *(opt., 0)* | `200 OK` (`RuleSectionResponse`) | Returns a chunk-aligned page of a section's Markdown content (`totalChunks`, `returnedChunks`, `truncated`, `nextOffsetChunks`). |
| `GET /api/rulebooks/{rulebookId}/chunks/{chunkId}` | Path `rulebookId`, `chunkId`, query `context` *(opt., `0..3`, default `0`)* | `200 OK` (`RuleChunkResponse`) | Returns a single chunk, optionally with preceding and following neighbor chunks. |
| `DELETE /api/rulebooks/{rulebookId}` | Path `rulebookId` | `204 No Content` | Deletes the rulebook, its sections/chunks (`ON DELETE CASCADE`), and the `.md` file on disk. |
| `GET /actuator/health`, `GET /actuator/info` | – | `200 OK` | Spring Boot Actuator health and info endpoints. |

Errors in `RulebookController` are returned as RFC 7807 `ProblemDetail` payloads (`404 Not Found` for missing IDs, `400 Bad Request` for invalid PDFs, validation errors, or disabled embedding models).

### All 5 MCP Tools (`RulebookMcpTools`)

| Tool Name | Parameters | Type & Requirement | Description |
|---|---|---|---|
| `list_rulebooks` | `gameSystem` | `String` *(optional)* | Lists available rulebooks, optionally filtered by game system. |
| `search_rules` | `query`<br>`rulebookId`<br>`page`<br>`maxResults`<br>`mode` | `String` *(required)*<br>`Long` *(optional)*<br>`Integer` *(optional, default `0`)*<br>`Integer` *(optional, default `10`, max `25`)*<br>`SearchMode` *(optional, default `HYBRID`: `HYBRID`, `KEYWORD`, `SEMANTIC`)* | Searches rulebooks via hybrid, keyword, or semantic search; returns matching chunks with `chunkId`, `sectionId`, `sectionPath`, `pageNumber`, `score`, and `hasMore`. |
| `get_rulebook_toc` | `rulebookId`<br>`query`<br>`maxDepth`<br>`limit`<br>`offset` | `Long` *(required)*<br>`String` *(optional)*<br>`Integer` *(optional)*<br>`Integer` *(optional, default `100`, max `500`)*<br>`Integer` *(optional, default `0`)* | Returns a filtered and bounded table of contents (`totalEntries`, `truncated`, `entries`). |
| `get_rulebook_section` | `rulebookId`<br>`sectionId`<br>`includeSubsections`<br>`maxChars`<br>`offsetChunks` | `Long` *(required)*<br>`Long` *(required)*<br>`Boolean` *(optional, default `true`)*<br>`Integer` *(optional, default `12000`, max `50000`)*<br>`Integer` *(optional, default `0`)* | Retrieves a chunk-aligned page of a section's Markdown content, optionally including nested subsections and `nextOffsetChunks` pagination. |
| `get_rule_chunk` | `rulebookId`<br>`chunkId`<br>`context` | `Long` *(required)*<br>`Long` *(required)*<br>`Integer` *(optional, `0..3`, default `0`)* | Retrieves a specific chunk by `chunkId`, optionally with `before`/`after` neighboring chunks. |
