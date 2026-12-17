package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.domain.Rulebook;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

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

}