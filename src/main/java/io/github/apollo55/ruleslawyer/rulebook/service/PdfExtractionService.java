package io.github.apollo55.ruleslawyer.rulebook.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

@Service
class PdfExtractionService {

    public record ExtractedPdf(int totalPages, List<PageText> pages) {}
    public record PageText(int pageNumber, String text) {}


    public ExtractedPdf extract(byte[] pdfBytes){


        ArrayList<PageText> pages = new ArrayList<>();
        int totalPages = 0;

        try(PDDocument doc = Loader.loadPDF(pdfBytes)) {

            totalPages = doc.getNumberOfPages();

            PDFTextStripper stripper = new PDFTextStripper();

            for(int page= 1; page <= doc.getNumberOfPages(); page++){
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(doc);
                if(!text.isBlank()) pages.add(new PageText(page, text));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("PDF konnte nicht gelesen werden", e);
        }

        return new ExtractedPdf(totalPages, pages);
    }

}
