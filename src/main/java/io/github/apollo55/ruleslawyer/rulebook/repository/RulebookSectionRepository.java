package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.domain.RulebookSection;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RulebookSectionRepository extends JpaRepository<RulebookSection, Long> {

    List<RulebookSection> findByRulebookIdOrderBySectionIndexAsc(Long rulebookId);

    Optional<RulebookSection> findByIdAndRulebookId(Long id, Long rulebookId);
}
