package io.github.apollo55.ruleslawyer.rulebook.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "rulebook_sections")
public class RulebookSection {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private int sectionIndex;

    @Column(name = "heading_level", nullable = false)
    private int level;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(nullable = false, length = 1000)
    private String sectionPath;

    private Integer startPage;

    private Integer endPage;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rulebook_id", nullable = false)
    private Rulebook rulebook;

    protected RulebookSection() {
    }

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
