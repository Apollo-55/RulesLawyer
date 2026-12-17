package io.github.apollo55.ruleslawyer.rulebook.domain;

import jakarta.persistence.*;

/**
 * JPA entity representing a heading-delimited section within a {@link Rulebook}.
 */
@Entity
@Table(name = "rulebook_sections")
public class RulebookSection {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 0-based position of this section within the owning rulebook. */
    private int sectionIndex;

    /** ATX heading depth ({@code 1}–{@code 6}), or {@code 1} for preamble/fallback sections. */
    @Column(name = "heading_level", nullable = false)
    private int level;

    @Column(nullable = false, length = 500)
    private String title;

    /** Hierarchical {@code " > "}-joined heading path from the root section to this section. */
    @Column(nullable = false, length = 1000)
    private String sectionPath;

    /** 1-based first page number covered by this section, or {@code null} if unknown. */
    private Integer startPage;

    /** 1-based last page number covered by this section, or {@code null} if unknown. */
    private Integer endPage;

    /** Owning rulebook that contains this section. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rulebook_id", nullable = false)
    private Rulebook rulebook;

    /** Default constructor required by JPA. */
    protected RulebookSection() {
    }

    /**
     * Creates a section entry with its structural position, heading metadata, and page span.
     *
     * @param sectionIndex 0-based position of this section in the rulebook
     * @param level        heading depth level
     * @param title        section heading title
     * @param sectionPath  hierarchical {@code " > "}-joined heading path
     * @param startPage    1-based starting page number, or {@code null} if unknown
     * @param endPage      1-based ending page number, or {@code null} if unknown
     */
    public RulebookSection(
            int sectionIndex,
            int level,
            String title,
            String sectionPath,
            Integer startPage,
            Integer endPage
    ) {
        this.sectionIndex = sectionIndex;
        this.level = level;
        this.title = title;
        this.sectionPath = sectionPath;
        this.startPage = startPage;
        this.endPage = endPage;
    }

    /**
     * Sets the owning rulebook reference when adding this section via {@link Rulebook#addSection(RulebookSection)}.
     *
     * @param rulebook owning rulebook entity
     */
    void setRulebook(Rulebook rulebook) {
        this.rulebook = rulebook;
    }

    public Long getId() { return id; }
    public int getSectionIndex() { return sectionIndex; }
    public int getLevel() { return level; }
    public String getTitle() { return title; }
    public String getSectionPath() { return sectionPath; }
    public Integer getStartPage() { return startPage; }
    public Integer getEndPage() { return endPage; }
    public Rulebook getRulebook() { return rulebook; }
}
