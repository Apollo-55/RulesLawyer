# RulesLawyer Backlog & Upgrade Roadmap

## Completed (Phase 2 — PostgreSQL & Hybrid Search)
- [x] Switch persistence from H2 to PostgreSQL + `pgvector` (Docker Compose, Flyway migrations, Testcontainers for integration tests).
- [x] Add PostgreSQL Full-Text Search (`tsvector` + GIN index) on `rule_chunks` for exact RPG terms, dice expressions, spell names, and numbers.
- [x] Add `pgvector` embeddings (`vector(384)` + HNSW index) on `rule_chunks` for semantic / natural-language queries (including cross-language queries).
- [x] Implement Hybrid Search combining FTS and `pgvector` cosine similarity via Reciprocal Rank Fusion (RRF) plus `sectionTitle` / `sectionPath` boosting.
- [x] Integrate Spring AI `EmbeddingModel` for batch embedding generation during rulebook import and re-embedding endpoints.

## Future Upgrades (Long-Term)
- **Docling (`docling-serve` Docker sidecar):** Add an alternative `RulebookExtractor` implementation (`DoclingRulebookExtractor`), switchable via configuration property (e.g. `ruleslawyer.extractor=opendataloader|docling`), for complex multi-column RPG layouts, nested statblocks, and OCR/scanned PDFs.
- **Cloud PDF-to-Markdown APIs (LlamaParse, Mistral OCR, etc.):** Optional `RulebookExtractor` implementation for offloading difficult layouts or scanned documents to managed APIs.
- **In-place Markdown Editing & Re-indexing:** Allow editing and re-indexing stored rulebook Markdown files for existing rulebooks.
