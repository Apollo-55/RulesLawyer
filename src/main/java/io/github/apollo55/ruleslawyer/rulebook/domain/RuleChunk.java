package io.github.apollo55.ruleslawyer.rulebook.domain;

import jakarta.persistence.*;

/**
 * JPA entity representing a single searchable text chunk extracted from a {@link Rulebook}.
 */
@Entity
@Table(name = "rule_chunks")
public class RuleChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 1-based page number where this chunk begins, or {@code null} if unknown. */
    private Integer pageNumber;

    /** 0-based document-wide sequential index of this chunk across all sections. */
    private int chunkIndex;

    /** Enclosing section for this chunk, or {@code null} if unassociated. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "section_id")
    private RulebookSection section;

    /** Denormalized title of the enclosing section for query and display convenience. */
    @Column(length = 500)
    private String sectionTitle;

    /** Denormalized hierarchical heading path of the enclosing section. */
    @Column(length = 1000)
    private String sectionPath;

    /** Chunk text content stored as an unbounded {@code TEXT} column. */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    /** PostgreSQL full-text search configuration name applied to this chunk by the DB trigger. */
    @Column(name = "fts_language", nullable = false, length = 32)
    private String ftsLanguage = "english";

    /** Owning rulebook that contains this chunk. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rulebook_id", nullable = false)
    private Rulebook rulebook;

    /** Default constructor required by JPA. */
    protected RuleChunk() {
    }

    /**
     * Creates a text chunk using {@code "english"} as the default FTS language.
     *
     * @param pageNumber   1-based starting page number, or {@code null} if unknown
     * @param chunkIndex   0-based document-wide index of this chunk
     * @param section      enclosing {@link RulebookSection}, or {@code null}
     * @param sectionTitle title of the enclosing section
     * @param sectionPath  hierarchical {@code " > "}-joined path of the enclosing section
     * @param content      chunk text content
     */
    public RuleChunk(
            Integer pageNumber,
            int chunkIndex,
            RulebookSection section,
            String sectionTitle,
            String sectionPath,
            String content
    ) {
        this(pageNumber, chunkIndex, section, sectionTitle, sectionPath, content, "english");
    }

    /**
     * Creates a text chunk with its page reference, sequential position, section metadata, text body, and FTS language.
     *
     * @param pageNumber   1-based starting page number, or {@code null} if unknown
     * @param chunkIndex   0-based document-wide index of this chunk
     * @param section      enclosing {@link RulebookSection}, or {@code null}
     * @param sectionTitle title of the enclosing section
     * @param sectionPath  hierarchical {@code " > "}-joined path of the enclosing section
     * @param content      chunk text content
     * @param ftsLanguage  PostgreSQL FTS configuration name (defaults to {@code "english"} when blank)
     */
    public RuleChunk(
            Integer pageNumber,
            int chunkIndex,
            RulebookSection section,
            String sectionTitle,
            String sectionPath,
            String content,
            String ftsLanguage
    ) {
        this.pageNumber = pageNumber;
        this.chunkIndex = chunkIndex;
        this.section = section;
        this.sectionTitle = sectionTitle;
        this.sectionPath = sectionPath;
        this.content = content;
        this.ftsLanguage = (ftsLanguage == null || ftsLanguage.isBlank()) ? "english" : ftsLanguage.strip();
    }

    /**
     * Sets the owning rulebook reference when adding this chunk via {@link Rulebook#addChunk(RuleChunk)}.
     *
     * @param rulebook owning rulebook entity
     */
    void setRulebook(Rulebook rulebook) {
        this.rulebook = rulebook;
    }

    public Long getId() { return id; }
    public Integer getPageNumber() { return pageNumber; }
    public int getChunkIndex() { return chunkIndex; }
    public RulebookSection getSection() { return section; }
    public String getSectionTitle() { return sectionTitle; }
    public String getSectionPath() { return sectionPath; }
    public String getContent() { return content; }
    public String getFtsLanguage() { return ftsLanguage; }
    public void setFtsLanguage(String ftsLanguage) {
        this.ftsLanguage = (ftsLanguage == null || ftsLanguage.isBlank()) ? "english" : ftsLanguage.strip();
    }
    public Rulebook getRulebook() { return rulebook; }
}
