package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.domain.RulebookSection;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA repository for {@link RulebookSection} entities.
 */
public interface RulebookSectionRepository extends JpaRepository<RulebookSection, Long> {

    /**
     * Retrieves all sections belonging to a rulebook in ascending document order.
     *
     * @param rulebookId identifier of the owning rulebook
     * @return ordered list of sections for the rulebook
     */
    List<RulebookSection> findByRulebookIdOrderBySectionIndexAsc(Long rulebookId);

    /**
     * Retrieves a section by its identifier only if it belongs to the specified rulebook.
     *
     * @param id         section identifier
     * @param rulebookId identifier of the owning rulebook
     * @return the matching section, or empty if not found in that rulebook
     */
    Optional<RulebookSection> findByIdAndRulebookId(Long id, Long rulebookId);
}
