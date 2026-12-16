package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.domain.Rulebook;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RulebookRepository extends JpaRepository<Rulebook, Long> {

    List<Rulebook> findByGameSystemIgnoreCase(String gameSystem);

}