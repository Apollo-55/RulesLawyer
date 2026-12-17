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

    /** Owning rulebook that contains this chunk. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rulebook_id", nullable = false)
    private Rulebook rulebook;

    /** Default constructor required by JPA. */
    protected RuleChunk() {
    }

    /**
     * Creates a text chunk with its page reference, sequential position, section metadata, and text body.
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
        this.pageNumber = pageNumber;
        this.chunkIndex = chunkIndex;
        this.section = section;
        this.sectionTitle = sectionTitle;
        this.sectionPath = sectionPath;
        this.content = content;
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
    public Rulebook getRulebook() { return rulebook; }
}
