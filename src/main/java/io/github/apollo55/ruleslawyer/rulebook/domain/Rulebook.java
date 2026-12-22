package io.github.apollo55.ruleslawyer.rulebook.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * JPA entity representing an imported rulebook and its persisted metadata, sections, and text chunks.
 */
@Entity
@Table(name = "rulebooks")
public class Rulebook {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String gameSystem;

    /** PostgreSQL full-text search configuration name for this rulebook (e.g. {@code "english"}, {@code "german"}). */
    @Column(nullable = false, length = 32)
    private String language = "english";

    private int pageCount;

    /** Storage filename or key for the persisted Markdown document, or {@code null} until saved. */
    @Column(length = 500)
    private String markdownFile;

    /** Identifier of the embedding model last used to embed this rulebook's chunks, or {@code null} if unembedded. */
    @Column(length = 200)
    private String embeddingModel;

    /** Immutable timestamp recording when this rulebook entry was created. */
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    /** Ordered text chunks belonging to this rulebook; managed via cascade and orphan removal. */
    @OneToMany(mappedBy = "rulebook", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RuleChunk> chunks = new ArrayList<>();

    /** Heading-delimited sections belonging to this rulebook; managed via cascade and orphan removal. */
    @OneToMany(mappedBy = "rulebook", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RulebookSection> sections = new ArrayList<>();

    /** Default constructor required by JPA. */
    protected Rulebook() {
    }

    /**
     * Creates a new rulebook with the given metadata using {@code "english"} as the default FTS language.
     *
     * @param title      display title of the rulebook
     * @param gameSystem tabletop game system name
     * @param pageCount  total page count of the source document
     */
    public Rulebook(String title, String gameSystem, int pageCount) {
        this(title, gameSystem, pageCount, "english");
    }

    /**
     * Creates a new rulebook with the given metadata and FTS language, initializing {@code createdAt} to the current instant.
     *
     * @param title      display title of the rulebook
     * @param gameSystem tabletop game system name
     * @param pageCount  total page count of the source document
     * @param language   PostgreSQL FTS configuration name (defaults to {@code "english"} when blank)
     */
    public Rulebook(String title, String gameSystem, int pageCount, String language) {
        this.title = title;
        this.gameSystem = gameSystem;
        this.language = (language == null || language.isBlank()) ? "english" : language.strip();
        this.pageCount = pageCount;
        this.createdAt = Instant.now();
    }

    /**
     * Appends a chunk to this rulebook and sets its owning {@code rulebook} reference.
     *
     * @param chunk chunk to associate with this rulebook
     */
    public void addChunk(RuleChunk chunk) {
        chunks.add(chunk);
        chunk.setRulebook(this);
    }

    /**
     * Appends a section to this rulebook and sets its owning {@code rulebook} reference.
     *
     * @param section section to associate with this rulebook
     */
    public void addSection(RulebookSection section) {
        sections.add(section);
        section.setRulebook(this);
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public String getGameSystem() { return gameSystem; }
    public String getLanguage() { return language; }
    public void setLanguage(String language) {
        this.language = (language == null || language.isBlank()) ? "english" : language.strip();
    }
    public int getPageCount() { return pageCount; }
    public String getMarkdownFile() { return markdownFile; }
    public void setMarkdownFile(String markdownFile) { this.markdownFile = markdownFile; }
    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }
    public Instant getCreatedAt() { return createdAt; }
    public List<RuleChunk> getChunks() { return chunks; }
    public List<RulebookSection> getSections() { return sections; }
}
