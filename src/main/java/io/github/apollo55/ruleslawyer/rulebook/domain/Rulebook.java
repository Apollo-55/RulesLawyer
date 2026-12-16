package io.github.apollo55.ruleslawyer.rulebook.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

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

    private int pageCount;

    @Column(length = 500)
    private String markdownFile;

    @Column(length = 200)
    private String embeddingModel;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "rulebook", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RuleChunk> chunks = new ArrayList<>();

    @OneToMany(mappedBy = "rulebook", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RulebookSection> sections = new ArrayList<>();

    protected Rulebook() {
    }

    public Rulebook(String title, String gameSystem, int pageCount) {
        this.title = title;
        this.gameSystem = gameSystem;
        this.pageCount = pageCount;
        this.createdAt = Instant.now();
    }

    public void addChunk(RuleChunk chunk) {
        chunks.add(chunk);
        chunk.setRulebook(this);
    }

    public void addSection(RulebookSection section) {
        sections.add(section);
        section.setRulebook(this);
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public String getGameSystem() { return gameSystem; }
    public int getPageCount() { return pageCount; }
    public String getMarkdownFile() { return markdownFile; }
    public void setMarkdownFile(String markdownFile) { this.markdownFile = markdownFile; }
    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }
    public Instant getCreatedAt() { return createdAt; }
    public List<RuleChunk> getChunks() { return chunks; }
    public List<RulebookSection> getSections() { return sections; }
}
