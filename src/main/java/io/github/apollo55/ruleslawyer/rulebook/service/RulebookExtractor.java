package io.github.apollo55.ruleslawyer.rulebook.service;

public interface RulebookExtractor {

    ExtractedDocument extract(byte[] pdfBytes);

    record ExtractedDocument(int totalPages, String markdown) {}
}
