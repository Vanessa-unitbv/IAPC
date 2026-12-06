package com.edupulse.ragcommon.chunking;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Extracts text page by page with PDFBox.
 *
 * <p>{@code sortByPosition = true} orders text by y then x. It helps when the content stream is in a strange order,
 * but on tables and multi-column pages it can interleave the lines of neighbouring cells/columns.
 * {@code false} keeps the content-stream order, which for most generated PDFs follows the logical reading order.
 * It is configurable so both can be compared on the sample PDFs (a table PDF and a multi-column PDF).
 */
public class PdfTextExtractor {

    public enum LayoutMode { LEGACY, AUTO }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PdfTextExtractor.class);

    private final boolean sortByPosition;
    private final LayoutMode layoutMode;

    /** Default keeps the previous behaviour (sorting enabled). */
    public PdfTextExtractor() {
        this(true, LayoutMode.LEGACY);
    }

    public PdfTextExtractor(boolean sortByPosition) {
        this(sortByPosition, LayoutMode.LEGACY);
    }

    public PdfTextExtractor(boolean sortByPosition, LayoutMode layoutMode) {
        this.sortByPosition = sortByPosition;
        this.layoutMode = Objects.requireNonNull(layoutMode, "layoutMode");
    }

    /** A PDF file on disk (Story 1). */
    public List<StructureAwareSplitter.PageText> extract(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return extract(doc, pdf.getFileName().toString());
        }
    }

    /** A PDF already in memory, e.g. downloaded from a URL (Story 2). {@code name} is only used in log messages. */
    public List<StructureAwareSplitter.PageText> extract(byte[] pdf, String name) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return extract(doc, name);
        }
    }

    private List<StructureAwareSplitter.PageText> extract(PDDocument doc, String name) throws IOException {
        List<String> raws = new ArrayList<>();
        PageLayoutExtractor layout = layoutMode == LayoutMode.AUTO ? new PageLayoutExtractor() : null;
        Map<PageLayoutExtractor.Kind, Integer> layouts = new EnumMap<>(PageLayoutExtractor.Kind.class);
        int legacyFallbackPages = 0;
        int total = doc.getNumberOfPages();
        for (int page = 1; page <= total; page++) {
            String raw;
            if (layout == null) {
                raw = legacyText(doc, page);
            } else {
                PageLayoutExtractor.Result result = layout.analyze(doc, page);
                layouts.merge(result.kind(), 1, Integer::sum);
                raw = result.text();
                if (raw == null || raw.isBlank()) {
                    raw = legacyText(doc, page);
                    legacyFallbackPages++;
                }
                log.debug("{} page {}: {} ({} columns)", name, page, result.kind(), result.columns());
            }
            raws.add(raw);
        }
        // the whole document decides how a word split by a line-end hyphen is rejoined
        String vocabulary = String.join("\n", raws);
        List<StructureAwareSplitter.PageText> pages = new ArrayList<>();
        for (int i = 0; i < raws.size(); i++) {
            pages.add(new StructureAwareSplitter.PageText(i + 1, TextCleaner.clean(raws.get(i), vocabulary)));
        }
        if (layout != null) {
            log.info("{}: page layouts {}, legacy fallback pages {}", name, layouts, legacyFallbackPages);
        }
        PageNoiseFilter.Result filtered = PageNoiseFilter.apply(pages);
        if (filtered.removedLines() > 0) {
            log.info("{}: removed {} repeated header/footer/page-number lines", name, filtered.removedLines());
        }
        return filtered.pages();
    }

    private String legacyText(PDDocument doc, int page) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setSortByPosition(sortByPosition);
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        return stripper.getText(doc);
    }
}