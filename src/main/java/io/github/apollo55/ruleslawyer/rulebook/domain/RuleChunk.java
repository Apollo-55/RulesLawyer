package io.github.apollo55.ruleslawyer.rulebook.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "rule_chunks")
public class RuleChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Integer pageNumber;

    private int chunkIndex;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "section_id")
    private RulebookSection section;

    @Column(length = 500)
    private String sectionTitle;

    @Column(length = 1000)
    private String sectionPath;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rulebook_id", nullable = false)
    private Rulebook rulebook;

    protected RuleChunk() {
    }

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
