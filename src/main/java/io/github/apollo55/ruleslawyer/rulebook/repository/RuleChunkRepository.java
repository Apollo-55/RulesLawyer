package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA repository for {@link RuleChunk} entities.
 */
public interface RuleChunkRepository extends JpaRepository<RuleChunk, Long> {

    /**
     * Retrieves a chunk by its identifier only if it belongs to the specified rulebook.
     *
     * @param id         chunk identifier
     * @param rulebookId identifier of the owning rulebook
     * @return the matching chunk, or empty if not found in that rulebook
     */
    Optional<RuleChunk> findByIdAndRulebookId(Long id, Long rulebookId);

    /**
     * Retrieves all chunks belonging to a rulebook ordered by ascending chunk index.
     *
     * @param rulebookId identifier of the owning rulebook
     * @return ordered list of chunks for the rulebook
     */
    List<RuleChunk> findByRulebookIdOrderByChunkIndexAsc(Long rulebookId);

    /**
     * Retrieves chunks in a rulebook that belong to any of the given sections, ordered by ascending chunk index.
     *
     * @param rulebookId identifier of the owning rulebook
     * @param sectionIds identifiers of the sections to include
     * @return ordered list of matching chunks
     */
    List<RuleChunk> findByRulebookIdAndSectionIdInOrderByChunkIndexAsc(Long rulebookId, List<Long> sectionIds);

    /**
     * Retrieves chunks in a rulebook within an inclusive chunk index range, ordered by ascending chunk index.
     *
     * @param rulebookId identifier of the owning rulebook
     * @param startIndex inclusive starting chunk index
     * @param endIndex   inclusive ending chunk index
     * @return ordered list of chunks in the specified range
     */
    List<RuleChunk> findByRulebookIdAndChunkIndexBetweenOrderByChunkIndexAsc(
            Long rulebookId,
            int startIndex,
            int endIndex
    );
}
