package io.github.apollo55.ruleslawyer.rulebook.service;

public class RulebookSectionNotFoundException extends RuntimeException {

    public RulebookSectionNotFoundException(Long rulebookId, Long sectionId) {
        super("Section not found: rulebookId=" + rulebookId + ", sectionId=" + sectionId);
    }
}
