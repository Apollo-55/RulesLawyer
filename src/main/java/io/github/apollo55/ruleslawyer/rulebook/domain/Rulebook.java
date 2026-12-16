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

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "rulebook", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RuleChunk> chunks = new ArrayList<>();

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

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public String getGameSystem() { return gameSystem; }
    public int getPageCount() { return pageCount; }
    public Instant getCreatedAt() { return createdAt; }
    public List<RuleChunk> getChunks() { return chunks; }
}