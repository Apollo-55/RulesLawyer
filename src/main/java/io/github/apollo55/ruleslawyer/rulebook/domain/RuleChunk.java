package io.github.apollo55.ruleslawyer.rulebook.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "rule_chunks")
public class RuleChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private int pageNumber;

    private int chunkIndex;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rulebook_id", nullable = false)
    private Rulebook rulebook;

    protected RuleChunk() {
    }

    public RuleChunk(int pageNumber, int chunkIndex, String content) {
        this.pageNumber = pageNumber;
        this.chunkIndex = chunkIndex;
        this.content = content;
    }

    void setRulebook(Rulebook rulebook) {
        this.rulebook = rulebook;
    }

    public Long getId() { return id; }
    public int getPageNumber() { return pageNumber; }
    public int getChunkIndex() { return chunkIndex; }
    public String getContent() { return content; }
    public Rulebook getRulebook() { return rulebook; }
}