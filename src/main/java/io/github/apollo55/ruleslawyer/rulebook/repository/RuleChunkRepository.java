package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RuleChunkRepository extends JpaRepository<RuleChunk, Long> {

    Optional<RuleChunk> findByIdAndRulebookId(Long id, Long rulebookId);

    List<RuleChunk> findByRulebookIdOrderByChunkIndexAsc(Long rulebookId);

    List<RuleChunk> findByRulebookIdAndSectionIdInOrderByChunkIndexAsc(Long rulebookId, List<Long> sectionIds);

    List<RuleChunk> findByRulebookIdAndChunkIndexBetweenOrderByChunkIndexAsc(
            Long rulebookId,
            int startIndex,
            int endIndex
    );
}
