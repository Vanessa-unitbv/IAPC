package com.edupulse.ragcommon.chunking;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PageLayoutExtractorTest {

    @Test
    void detectsTwoColumnTextAndReadsEachColumnInOrder() throws IOException {
        try (PDDocument doc = loadPdf(twoColumnPdf())) {
            PageLayoutExtractor.Result result = new PageLayoutExtractor().analyze(doc, 1);

            assertEquals(PageLayoutExtractor.Kind.TWO_COLUMN_TEXT, result.kind());
            assertEquals(2, result.columns());
            assertTrue(result.text().indexOf("LEFT LINE 1") < result.text().indexOf("LEFT LINE 8"));
            assertTrue(result.text().indexOf("LEFT LINE 8") < result.text().indexOf("RIGHT LINE 1"));
            assertTrue(result.text().indexOf("RIGHT LINE 1") < result.text().indexOf("RIGHT LINE 8"));
        }
    }

    @Test
    void detectsTableAndKeepsCellsOnTheirPhysicalRows() throws IOException {
        try (PDDocument doc = loadPdf(tablePdf())) {
            PageLayoutExtractor.Result result = new PageLayoutExtractor().analyze(doc, 1);

            assertEquals(PageLayoutExtractor.Kind.TABLE, result.kind());
            assertEquals(3, result.columns());
            assertTrue(result.text().contains("ITEM 01 | Service A | 10 EUR"));
            assertTrue(result.text().contains("ITEM 08 | Service H | 80 EUR"));
        }
    }

    @Test
    void doesNotTreatShortTwoColumnTableCellsAsProse() throws IOException {
        try (PDDocument doc = loadPdf(twoColumnTablePdf())) {
            PageLayoutExtractor.Result result = new PageLayoutExtractor().analyze(doc, 1);

            assertEquals(PageLayoutExtractor.Kind.TABLE, result.kind());
            assertEquals(2, result.columns());
            assertTrue(result.text().contains("SERVICE 01 | 10 EUR"));
        }
    }

    @Test
    void singleColumnPageUsesLegacyFallback() throws IOException {
        try (PDDocument doc = loadPdf(singleColumnPdf())) {
            PageLayoutExtractor.Result result = new PageLayoutExtractor().analyze(doc, 1);

            assertEquals(PageLayoutExtractor.Kind.SINGLE_COLUMN, result.kind());
            assertEquals(1, result.columns());
            assertNull(result.text());
            assertFalse(result.kind() == PageLayoutExtractor.Kind.TABLE);
        }
    }

    // ---- tables drawn with borders ----

    @Test
    void ruledTableKeepsEachRowOnOneLineEvenWhenCellsWrap() throws IOException {
        List<Text> texts = List.of(
                new Text(76, 686, 10, "Service"), new Text(254, 686, 10, "Fee"),
                new Text(76, 668, 10, "Credit transfer to a micro-"), new Text(254, 668, 10, "12 LEI per"),
                new Text(76, 656, 10, "finance institution of"), new Text(254, 656, 10, "payment"),
                new Text(76, 644, 10, "another bank"),
                new Text(76, 618, 10, "Card replacement"), new Text(254, 618, 10, "50 LEI"));
        List<float[]> borders = grid(new float[]{72, 250, 450}, new float[]{700, 680, 630, 600});
        try (PDDocument doc = loadPdf(pdf(texts, borders))) {
            PageLayoutExtractor.Result result = new PageLayoutExtractor().analyze(doc, 1);

            assertEquals(PageLayoutExtractor.Kind.RULED_TABLE, result.kind());
            assertEquals(List.of(
                    "Service | Fee",
                    "Credit transfer to a microfinance institution of another bank | 12 LEI per payment",
                    "Card replacement | 50 LEI"), result.text().lines().toList());
        }
    }

    @Test
    void headerAboveTheGridSuppliesAMissingColumnBorder() throws IOException {
        List<Text> texts = new ArrayList<>(List.of(
                // titles drawn above the borders; INSTRUMENTS and PROCEDURES share one bordered column
                new Text(76, 712, 8, "DONOR"), new Text(254, 712, 8, "INSTRUMENTS"),
                new Text(400, 712, 8, "PROCEDURES"),
                new Text(76, 686, 10, "Donor A"), new Text(254, 686, 10, "Grants to MFIs"),
                new Text(400, 686, 10, "Apply at local"), new Text(254, 674, 10, "and governments"),
                new Text(400, 674, 10, "embassies")));
        List<float[]> borders = grid(new float[]{72, 250, 540}, new float[]{700, 650});
        try (PDDocument doc = loadPdf(pdf(texts, borders))) {
            PageLayoutExtractor.Result result = new PageLayoutExtractor().analyze(doc, 1);

            assertEquals(PageLayoutExtractor.Kind.RULED_TABLE, result.kind());
            assertEquals(List.of(
                    "DONOR | INSTRUMENTS | PROCEDURES",
                    "Donor A | Grants to MFIs and governments | Apply at local embassies"),
                    result.text().lines().toList());
        }
    }

    @Test
    void frameAroundOrdinaryTextIsNotATable() throws IOException {
        List<Text> texts = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            texts.add(new Text(80, 690 - i * 14, 10, "A framed paragraph line that reads across the box."));
        }
        List<float[]> frame = grid(new float[]{72, 400}, new float[]{705, 580});
        try (PDDocument doc = loadPdf(pdf(texts, frame))) {
            PageLayoutExtractor.Result result = new PageLayoutExtractor().analyze(doc, 1);

            assertEquals(PageLayoutExtractor.Kind.SINGLE_COLUMN, result.kind());
            assertNull(result.text());
        }
    }

    // ---- columns ----

    @Test
    void narrowSideBarIsReadOnItsOwnBeforeTheColumns() throws IOException {
        List<Text> texts = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            texts.add(new Text(150, 700 - i * 12, 9, String.format("left column prose line %02d goes on", i + 1)));
            texts.add(new Text(380, 700 - i * 12, 9, String.format("right column prose line %02d goes on", i + 1)));
        }
        // side bar on its own baselines (5 pt off the body lines)
        texts.add(new Text(40, 591, 8, "No. 68"));
        texts.add(new Text(40, 579, 8, "March 2011"));
        texts.add(new Text(40, 567, 8, "J. Author"));
        try (PDDocument doc = loadPdf(pdf(texts, List.of()))) {
            PageLayoutExtractor.Result result = new PageLayoutExtractor().analyze(doc, 1);
            String text = result.text();

            assertEquals(3, result.columns());
            assertTrue(text.contains("No. 68\nMarch 2011\nJ. Author"), text);
            assertTrue(text.indexOf("left column prose line 12") < text.indexOf("right column prose line 01"));
            assertFalse(text.contains("No. 68 "), "the side bar must not be glued to column text");
        }
    }

    @Test
    void largeInitialLetterIsPutInFrontOfTheFirstLine() throws IOException {
        List<Text> texts = new ArrayList<>();
        texts.add(new Text(72, 676, 30, "A"));
        for (int i = 0; i < 10; i++) {
            float x = i < 3 ? 100 : 72;
            String first = i == 0 ? "major obstacle to inclusion is cost" : "left column prose line goes on " + i;
            texts.add(new Text(x, 700 - i * 12, 9, first));
            texts.add(new Text(340, 700 - i * 12, 9, "right column prose line goes on " + i));
        }
        try (PDDocument doc = loadPdf(pdf(texts, List.of()))) {
            String text = new PageLayoutExtractor().analyze(doc, 1).text();

            assertTrue(text.startsWith("A major obstacle to inclusion is cost\nleft column prose line goes on 1"),
                    text);
        }
    }

    @Test
    void letterSpacedWordsAreJoinedBack() {
        List<PageLayoutExtractor.Word> words = new ArrayList<>();
        float x = 0;
        for (char c : "Structure".toCharArray()) {
            words.add(new PageLayoutExtractor.Word(x, x + 5, 100, 10, String.valueOf(c)));
            x += 8;
        }
        x += 10; // wider gap: next word
        for (char c : "Focus".toCharArray()) {
            words.add(new PageLayoutExtractor.Word(x, x + 5, 100, 10, String.valueOf(c)));
            x += 8;
        }
        words.add(new PageLayoutExtractor.Word(x + 20, x + 40, 100, 10, "is"));

        List<String> joined = PageLayoutExtractor.collapseLetterSpacing(words).stream()
                .map(PageLayoutExtractor.Word::text).toList();

        assertEquals(List.of("Structure", "Focus", "is"), joined);
    }

    @Test
    void shortOrdinaryWordsAreNotJoined() {
        List<PageLayoutExtractor.Word> words = List.of(
                new PageLayoutExtractor.Word(0, 5, 100, 10, "I"),
                new PageLayoutExtractor.Word(8, 20, 100, 10, "am"),
                new PageLayoutExtractor.Word(23, 28, 100, 10, "a"),
                new PageLayoutExtractor.Word(31, 60, 100, 10, "student"));

        assertEquals(words, PageLayoutExtractor.collapseLetterSpacing(words));
    }

    private record Text(float x, float y, float size, String text) { }

    /** Borders of a grid: vertical lines at {@code xs}, horizontal lines at {@code ys} (PDF coordinates). */
    private static List<float[]> grid(float[] xs, float[] ys) {
        List<float[]> lines = new ArrayList<>();
        for (float y : ys) {
            lines.add(new float[]{xs[0], y, xs[xs.length - 1], y});
        }
        for (float x : xs) {
            lines.add(new float[]{x, ys[0], x, ys[ys.length - 1]});
        }
        return lines;
    }

    private static byte[] pdf(List<Text> texts, List<float[]> lines) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                for (float[] line : lines) {
                    content.moveTo(line[0], line[1]);
                    content.lineTo(line[2], line[3]);
                    content.stroke();
                }
                for (Text text : texts) {
                    content.beginText();
                    content.setFont(font, text.size());
                    content.newLineAtOffset(text.x(), text.y());
                    content.showText(text.text());
                    content.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static PDDocument loadPdf(byte[] bytes) throws IOException {
        return Loader.loadPDF(bytes);
    }

    private static byte[] twoColumnPdf() throws IOException {
        String[][] rows = new String[8][2];
        for (int i = 0; i < rows.length; i++) {
            rows[i][0] = "LEFT LINE " + (i + 1) + " CONTINUES HERE";
            rows[i][1] = "RIGHT LINE " + (i + 1) + " CONTINUES HERE";
        }
        return pdfWithRows(rows, new float[]{72, 340});
    }

    private static byte[] tablePdf() throws IOException {
        String[][] rows = new String[8][3];
        for (int i = 0; i < rows.length; i++) {
            rows[i][0] = String.format("ITEM %02d", i + 1);
            rows[i][1] = "Service " + (char) ('A' + i);
            rows[i][2] = (10 * (i + 1)) + " EUR";
        }
        return pdfWithRows(rows, new float[]{72, 240, 420});
    }

    private static byte[] singleColumnPdf() throws IOException {
        String[][] rows = new String[8][1];
        for (int i = 0; i < rows.length; i++) {
            rows[i][0] = "A regular paragraph line with consistent single column text.";
        }
        return pdfWithRows(rows, new float[]{72});
    }

    private static byte[] twoColumnTablePdf() throws IOException {
        String[][] rows = new String[8][2];
        for (int i = 0; i < rows.length; i++) {
            rows[i][0] = String.format("SERVICE %02d", i + 1);
            rows[i][1] = (10 * (i + 1)) + " EUR";
        }
        return pdfWithRows(rows, new float[]{72, 420});
    }

    private static byte[] pdfWithRows(String[][] rows, float[] xPositions) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                for (int row = 0; row < rows.length; row++) {
                    for (int column = 0; column < rows[row].length; column++) {
                        String text = rows[row][column];
                        if (text == null || text.isBlank()) {
                            continue;
                        }
                        content.beginText();
                        content.setFont(font, 12);
                        content.newLineAtOffset(xPositions[column], 700 - row * 24);
                        content.showText(text);
                        content.endText();
                    }
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
