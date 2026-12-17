package io.github.apollo55.ruleslawyer.rulebook.service;

/**
 * Thrown when a requested section ID does not exist within the given rulebook.
 */
public class RulebookSectionNotFoundException extends RuntimeException {

    /**
     * Creates an exception for the missing rulebook section.
     *
     * @param rulebookId identifier of the parent rulebook
     * @param sectionId  identifier of the section that could not be found
     */
    public RulebookSectionNotFoundException(Long rulebookId, Long sectionId) {
        super("Section not found: rulebookId=" + rulebookId + ", sectionId=" + sectionId);
    }
}
