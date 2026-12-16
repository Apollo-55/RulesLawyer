package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface RuleChunkRepository extends JpaRepository<RuleChunk, Long> {

    // 1. Derived Query: Spring baut das SQL automatisch aus dem Methodennamen
    List<RuleChunk> findByRulebookIdAndPageNumberOrderByChunkIndexAsc(Long rulebookId, int pageNumber);

    // 2. JPQL-Query für die Regelsuche
    @Query("""
            SELECT c FROM RuleChunk c
            JOIN FETCH c.rulebook r
            WHERE (:rulebookId IS NULL OR r.id = :rulebookId)
              AND LOWER(c.content) LIKE LOWER(CONCAT('%', :query, '%'))
            ORDER BY r.id, c.pageNumber, c.chunkIndex
            """)
    Slice<RuleChunk> searchByContent(
            @Param("rulebookId") Long rulebookId,
            @Param("query") String query,
            Pageable pageable
    );
}