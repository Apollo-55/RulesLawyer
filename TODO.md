# RulesLawyer Backlog & Upgrade Roadmap

## Current (Phase 2 — PostgreSQL & Hybrid Search)
- [x] Switch persistence from H2 to PostgreSQL + `pgvector` (Docker Compose, Flyway migrations, Testcontainers for integration tests).
- [x] Add PostgreSQL Full-Text Search (`tsvector` + GIN index) on `rule_chunks` for exact RPG terms, dice expressions, spell names, and numbers.
- [x] Add `pgvector` embeddings (`vector(384)` + HNSW index) on `rule_chunks` for semantic / natural-language queries (including cross-language queries).
- [x] Implement Hybrid Search combining FTS and `pgvector` cosine similarity via Reciprocal Rank Fusion (RRF) plus `sectionTitle` / `sectionPath` boosting.
- [x] Integrate Spring AI `EmbeddingModel` for batch embedding generation during rulebook import and re-embedding endpoints.
- [x] Add a simple swagger api ui.
- [ ] Add GitHub Actions


## Problems (Phase 2.5)
- [x] In multi-column PDFs: left and right columns are nested within each other (solved via optional `docling-serve` sidecar + OpenDataLoader fallback and heading cleanup)
- [x] Table of Contents sometimes includes full sections; this costs tokens (added `query`/`maxDepth`/`limit`/`offset` TOC filtering, `maxChars`/`offsetChunks` section pagination, preamble level alignment, and colon-label/tab sanitization).
- [x] Add a Language field to Rulebooks and adapt Postgres to search for those specific languages in this book.

## Next (Phase 3 — Security & Authentication)
- [ ] Add authentication & authorization (Spring Security — e.g., API keys / Bearer tokens or OAuth2) across all REST (`/api/rulebooks/**`) and MCP endpoints.
- [ ] Separate read/search permissions from admin/write actions (upload, delete, `re-embed`, and full `GET /api/rulebooks/{rulebookId}/markdown` export) to protect licensed content from unauthorized downloading or tampering.
- [ ] Add rate limiting and audit logging for uploads, deletions, and full-document downloads.
- [ ] Add Endpoint to get a generated mcp config.


## (Phase 4 — UI and foundry module)
- [ ] Add a working web interface for administration.
- [ ] Add a Foundry VTT module for in-game use.

## Future Upgrades (Long-Term)
- [x] **Docling (`docling-serve` Docker/Podman sidecar):** Implemented `DoclingRulebookExtractor` + `DelegatingRulebookExtractor` (switchable via `ruleslawyer.pdf.extractor=opendataloader|docling` or per-request `?extractor=`), automatic fallback to OpenDataLoader, and optional `docling-serve` Compose profile (`--profile docling`) with idle model unload and GPU override notes.
- [x] **Cloud PDF-to-Markdown APIs (LlamaParse, Mistral OCR, etc.):** Implemented extensible `NamedRulebookExtractor` plugin registry + `AbstractCloudRulebookExtractor` base (PDF chunk splitting, `Retry-After`/backoff retries, Markdown sanitization, fail-fast API-key validation) and added `MistralOcrRulebookExtractor` (`mistral-ocr`). Additional providers (LlamaParse, Datalab/Marker, etc.) can now be added as a single `@Service` class.
- **In-place Markdown Editing & Re-indexing:** Allow editing and re-indexing stored rulebook Markdown files for existing rulebooks.
- **Distinguish Rules, Lore, and Story books:** Add Resources for Lore background and specific Story information, like characters, backstories, locations, etc.
- **Restart not finished Jobs** When a Job fails restart it when possible and practical.
