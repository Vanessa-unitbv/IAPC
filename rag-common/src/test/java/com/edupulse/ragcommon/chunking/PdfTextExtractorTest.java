package com.edupulse.ragcommon.chunking;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PdfTextExtractorTest {

    /** Builds a small PDF in memory with one line of text per page. */
    private static byte[] pdfWithPages(String... pageTexts) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (String text : pageTexts) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                    content.beginText();
                    content.setFont(font, 12);
                    content.newLineAtOffset(72, 700);
                    content.showText(text);
                    content.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void extractsEveryPageOfAPdfInMemory() throws IOException {
        byte[] pdf = pdfWithPages("Deposits are guaranteed up to 100000 EUR", "Card fees are listed on the second page");
        List<StructureAwareSplitter.PageText> pages = new PdfTextExtractor().extract(pdf, "remote.pdf");
        assertEquals(2, pages.size());
        assertEquals(1, pages.get(0).page());
        assertEquals("Deposits are guaranteed up to 100000 EUR", pages.get(0).text());
        assertEquals(2, pages.get(1).page());
        assertEquals("Card fees are listed on the second page", pages.get(1).text());
    }

    @Test
    void rejectsBytesThatAreNotAPdf() {
        byte[] html = "<html><body>Not a PDF</body></html>".getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> new PdfTextExtractor().extract(html, "fake.pdf"));
    }

    @Test
    void autoModeUsesLegacyOutputForSingleColumnPages() throws IOException {
        byte[] pdf = pdfWithPages("Deposits are guaranteed up to 100000 EUR",
                "Card fees are listed on the second page");

        assertEquals(new PdfTextExtractor(true).extract(pdf, "single-column.pdf"),
                new PdfTextExtractor(true, PdfTextExtractor.LayoutMode.AUTO).extract(pdf, "single-column.pdf"));
    }

    @Test
    void autoModeReadsTwoColumnTextColumnByColumn() throws IOException {
        byte[] pdf = pdfWithTwoColumns();
        List<StructureAwareSplitter.PageText> pages =
                new PdfTextExtractor(true, PdfTextExtractor.LayoutMode.AUTO).extract(pdf, "two-column.pdf");

        assertEquals(1, pages.size());
        String text = pages.get(0).text();
        assertTrue(text.indexOf("LEFT LINE 1") < text.indexOf("LEFT LINE 8"));
        assertTrue(text.indexOf("LEFT LINE 8") < text.indexOf("RIGHT LINE 1"));
    }

    private static byte[] pdfWithTwoColumns() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                for (int i = 0; i < 8; i++) {
                    content.beginText();
                    content.setFont(font, 12);
                    content.newLineAtOffset(72, 700 - i * 24);
                    content.showText("LEFT LINE " + (i + 1) + " CONTINUES HERE");
                    content.endText();

                    content.beginText();
                    content.setFont(font, 12);
                    content.newLineAtOffset(340, 700 - i * 24);
                    content.showText("RIGHT LINE " + (i + 1) + " CONTINUES HERE");
                    content.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
