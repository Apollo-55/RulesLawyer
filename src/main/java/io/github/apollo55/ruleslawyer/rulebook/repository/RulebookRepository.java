package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.domain.Rulebook;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA repository for {@link Rulebook} entities.
 */
public interface RulebookRepository extends JpaRepository<Rulebook, Long> {

    /**
     * Finds all rulebooks matching the given game system name, ignoring case.
     *
     * @param gameSystem game system name to match
     * @return list of matching rulebooks
     */
    List<Rulebook> findByGameSystemIgnoreCase(String gameSystem);

    /**
     * Returns all distinct PostgreSQL FTS languages configured across stored rulebooks.
     *
     * @return distinct language names
     */
    @Query("SELECT DISTINCT r.language FROM Rulebook r")
    List<String> findDistinctLanguages();

    /**
     * Returns the configured PostgreSQL FTS language for a single rulebook.
     *
     * @param id rulebook identifier
     * @return the rulebook's language name, or empty if not found
     */
    @Query("SELECT r.language FROM Rulebook r WHERE r.id = :id")
    Optional<String> findLanguageById(@Param("id") Long id);

}