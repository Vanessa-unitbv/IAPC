package com.edupulse.ragcommon.chunking;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Per-page layout analysis.
 *
 * <ul>
 *   <li>Text is rebuilt from glyph positions: lines by baseline, words by horizontal gaps (letter-spaced headings
 *   such as "S t r u c t u r e" are joined back).</li>
 *   <li>Tables drawn with borders are found from the page graphics ({@link RulingTableDetector}); each table row is
 *   written on one line with its cells separated by {@code " | "}, a cell that wraps over several lines being joined
 *   back into one text.</li>
 *   <li>Text columns (including a narrow side bar) are read column by column; tables without borders are written
 *   row by row.</li>
 * </ul>
 *
 * Single-column pages without tables return {@code text == null}, so callers keep their existing extraction.
 */
public class PageLayoutExtractor {

    public enum Kind { SINGLE_COLUMN, TWO_COLUMN_TEXT, MULTI_COLUMN_TEXT, TABLE, RULED_TABLE }

    public record Result(Kind kind, int columns, String text) { }

    private static final int MIN_LINES = 6;
    private static final float MIN_GUTTER_EM = 1.0f;
    private static final float MIN_COLUMN_EM = 2.5f;
    private static final float CROSSING_LINES_FRACTION = 0.10f;
    private static final float MIN_COLUMN_LINE_SHARE = 0.30f;
    private static final float TEXT_FILL_THRESHOLD = 0.35f;
    private static final float MIN_TEXT_WORDS_PER_LINE = 4f;
    private static final float PARAGRAPH_GAP = 1.6f;
    /** A horizontal gap wider than this (in em) between two glyphs starts a new word. */
    private static final float WORD_GAP_EM = 0.18f;
    /** Largest gap (in em) between the letters of a letter-spaced word. */
    private static final float LETTER_SPACING_MAX_EM = 0.8f;
    /** Two baselines closer than this (pt) are the same physical line. */
    private static final float SAME_BASELINE = 1.0f;
    /** Glyphs whose baselines differ by less than this (in em of the smaller font) are on one line. */
    private static final float SAME_LINE_EM = 0.6f;
    /** An initial letter this many times larger than the body text is a drop cap. */
    private static final float DROP_CAP_RATIO = 2.0f;
    /** A side bar column shares a baseline with the main text on fewer than this fraction of its lines. */
    private static final float SIDEBAR_MAX_ALIGNED = 0.5f;
    /** A side bar is at most this fraction of the widest other column. */
    private static final float SIDEBAR_MAX_WIDTH = 0.6f;
    /** Lines at the top of a region in a font this much larger than the body are titles. */
    private static final float TITLE_SIZE_RATIO = 1.3f;
    /** A line without gaps that spans this share of the width runs across the columns. */
    private static final float WIDE_LINE_SHARE = 0.6f;
    /** The first/last line of a page separated by more than this (in leading) is a running header/footer. */
    private static final float ISOLATED_EDGE_GAP = 2.0f;
    private static final float TABLE_ROW_COVERAGE = 0.9f;
    private static final int MAX_TABLE_HEADER_LINES = 4;
    private static final float TABLE_HEADER_GAP_EM = 2.5f;
    /** A word may overhang a column border by this much (pt) and still belong to one column. */
    private static final float STRADDLE = 3f;
    /** Gap (in em) between two titles of one header cell that makes them two columns. */
    private static final float VIRTUAL_COLUMN_GAP_EM = 2.0f;
    /** Minimum gap (in em) between the titles of two neighbouring columns in a header line. */
    private static final float HEADER_CELL_GAP_EM = 0.8f;
    /** Narrowest empty strip (pt) in the table body that can hold a missing column border. */
    private static final float MIN_VIRTUAL_GUTTER = 3f;
    private static final float MAX_VIRTUAL_GUTTER_REACH = 10f;
    /** Narrowest table cell (pt); closer borders are a double border or a frame around the table. */
    private static final float MIN_CELL_WIDTH = 12f;

    private record Glyph(float x0, float x1, float y, float size, String text) {
        boolean blank() {
            return text.isBlank();
        }
    }

    record Word(float x0, float x1, float y, float size, String text) {
        float cx() {
            return (x0 + x1) / 2;
        }

        /** Vertical middle of the glyphs (y is the baseline, top-down). */
        float cy() {
            return y - 0.3f * size;
        }
    }

    private record Gutter(float start, float end) { float mid() { return (start + end) / 2; } }
    private record Column(float start, float end) { }
    private record Region(Kind kind, int columns, String text) { }
    private record Part(float y, String text) { }

    static final class Line {
        final float y;
        float size;
        final List<Word> words;
        /** Running header/footer or page number: kept out of the column flow. */
        boolean pinned;

        Line(float y, float size, List<Word> words) {
            this.y = y;
            this.size = size;
            this.words = words;
        }
    }

    private static final class Collector extends PDFTextStripper {
        final List<Glyph> upright = new ArrayList<>();
        final Map<Float, List<Glyph>> rotated = new LinkedHashMap<>();

        Collector() throws IOException {
            setSortByPosition(false);
        }

        @Override
        protected void processTextPosition(TextPosition position) {
            String text = position.getUnicode();
            if (text == null || text.isEmpty()) {
                return;
            }
            float size = Math.max(position.getFontSizeInPt(), position.getHeightDir());
            float x = position.getXDirAdj();
            Glyph glyph = new Glyph(x, x + position.getWidthDirAdj(), position.getYDirAdj(), size, text);
            List<Glyph> target = position.getDir() == 0
                    ? upright
                    : rotated.computeIfAbsent(position.getDir(), dir -> new ArrayList<>());
            if (!isOverprint(target, glyph)) {
                target.add(glyph);
            }
        }

        /** Same glyph drawn again at (almost) the same place: simulated bold or shadow. */
        private static boolean isOverprint(List<Glyph> glyphs, Glyph glyph) {
            for (int i = glyphs.size() - 1; i >= Math.max(0, glyphs.size() - 4); i--) {
                Glyph other = glyphs.get(i);
                if (other.text().equals(glyph.text()) && Math.abs(other.x0() - glyph.x0()) < 1f
                        && Math.abs(other.y() - glyph.y()) < 1f) {
                    return true;
                }
            }
            return false;
        }
    }

    public Result analyze(PDDocument doc, int pageNo) throws IOException {
        Collector collector = new Collector();
        collector.setStartPage(pageNo);
        collector.setEndPage(pageNo);
        collector.writeText(doc, Writer.nullWriter());

        List<Line> lines = buildLines(collector.upright);
        if (lines.isEmpty()) {
            return new Result(Kind.SINGLE_COLUMN, 1, null);
        }
        float size = median(lines.stream().map(line -> line.size).toList());
        pinIsolatedEdgeLines(lines, size);

        List<RulingTableDetector.Table> tables = RulingTableDetector.detect(doc, pageNo);
        if (!tables.isEmpty()) {
            Result withTables = analyzeWithTables(lines, tables, size, collector.rotated);
            if (withTables != null) {
                return withTables;
            }
        }

        Region region = layoutRegion(lines, size);
        if (region.kind() == Kind.SINGLE_COLUMN) {
            return new Result(Kind.SINGLE_COLUMN, 1, null);
        }
        return new Result(region.kind(), region.columns(), withRotated(region.text(), collector.rotated));
    }

    // ---- lines and words ----

    /** Glyphs on one exact baseline. */
    private static final class Baseline {
        final float y;
        final List<Glyph> glyphs = new ArrayList<>();
        float size;

        Baseline(float y) {
            this.y = y;
        }

        int visible() {
            return (int) glyphs.stream().filter(glyph -> !glyph.blank()).count();
        }
    }

    /** Baselines merged into one physical line. */
    private static final class LineBuilder {
        final List<Baseline> parts = new ArrayList<>();
        final List<float[]> spans = new ArrayList<>();
        Baseline main;

        void add(Baseline baseline) {
            parts.add(baseline);
            for (Glyph glyph : baseline.glyphs) {
                if (!glyph.blank()) {
                    spans.add(new float[]{glyph.x0(), glyph.x1()});
                }
            }
            if (main == null || baseline.visible() > main.visible()) {
                main = baseline; // the line's baseline is the one of its main text, not a superscript or initial
            }
        }

        boolean overlaps(Baseline baseline) {
            for (Glyph glyph : baseline.glyphs) {
                if (glyph.blank()) {
                    continue;
                }
                for (float[] span : spans) {
                    if (Math.min(span[1], glyph.x1()) - Math.max(span[0], glyph.x0()) > 1f) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    /**
     * Glyphs are first grouped by exact baseline; a baseline then joins a nearby line (superscripts, an initial
     * letter, a side bar on a slightly different baseline) only if it does not overlap that line horizontally: two
     * lines of the same column always overlap, so they are never merged.
     */
    static List<Line> buildLines(List<Glyph> glyphs) {
        List<Glyph> sorted = new ArrayList<>(glyphs);
        sorted.sort(Comparator.comparingDouble(Glyph::y));
        List<Baseline> baselines = new ArrayList<>();
        Baseline current = null;
        for (Glyph glyph : sorted) {
            if (current == null || glyph.y() - current.y > SAME_BASELINE) {
                current = new Baseline(glyph.y());
                baselines.add(current);
            }
            current.glyphs.add(glyph);
            if (!glyph.blank()) {
                current.size = Math.max(current.size, glyph.size());
            }
        }

        float body = median(sorted.stream().filter(glyph -> !glyph.blank()).map(Glyph::size).toList());
        // capped near the body size: a large initial letter must not pull two text lines together
        float maxTolerance = SAME_LINE_EM * 1.5f * (body > 0 ? body : 10f);
        List<LineBuilder> builders = new ArrayList<>();
        for (Baseline baseline : baselines) {
            LineBuilder target = null;
            float best = Float.MAX_VALUE;
            for (int i = builders.size() - 1; i >= 0; i--) {
                LineBuilder builder = builders.get(i);
                float dy = Math.abs(baseline.y - builder.main.y);
                if (baseline.y - builder.main.y > 2 * maxTolerance) {
                    break;
                }
                float tolerance = Math.min(SAME_LINE_EM * Math.max(baseline.size, builder.main.size), maxTolerance);
                if (dy <= tolerance && dy < best && !builder.overlaps(baseline)) {
                    target = builder;
                    best = dy;
                }
            }
            if (target == null) {
                target = new LineBuilder();
                builders.add(target);
            }
            target.add(baseline);
        }

        List<Line> lines = new ArrayList<>();
        for (LineBuilder builder : builders) {
            List<Glyph> lineGlyphs = new ArrayList<>();
            for (Baseline part : builder.parts) {
                lineGlyphs.addAll(part.glyphs);
            }
            List<Word> words = collapseLetterSpacing(words(lineGlyphs));
            if (!words.isEmpty()) {
                float lineSize = 0;
                for (Word word : words) {
                    lineSize = Math.max(lineSize, word.size());
                }
                lines.add(new Line(builder.main.y, lineSize, words));
            }
        }
        lines.sort(Comparator.comparingDouble(line -> line.y));
        attachDropCaps(lines);
        return lines;
    }

    /**
     * A large initial letter spanning several lines ("A" of "A major obstacle") sits on the baseline of a lower line;
     * it belongs in front of the first line it spans.
     */
    private static void attachDropCaps(List<Line> lines) {
        List<Float> sizes = new ArrayList<>();
        for (Line line : lines) {
            for (Word word : line.words) {
                sizes.add(word.size());
            }
        }
        float body = median(sizes);
        for (Line line : lines) {
            for (int i = 0; i < line.words.size(); i++) {
                Word cap = line.words.get(i);
                if (cap.text().length() != 1 || !Character.isLetter(cap.text().charAt(0))
                        || cap.size() < DROP_CAP_RATIO * body) {
                    continue;
                }
                for (Line target : lines) {
                    if (target.y < cap.y() - 1.2f * cap.size() || target.y > cap.y() + 1f) {
                        continue;
                    }
                    Word next = null;
                    for (Word word : target.words) {
                        if (word != cap && word.x0() >= cap.x1() - 1f && word.x0() <= cap.x1() + 2 * body
                                && (next == null || word.x0() < next.x0())) {
                            next = word;
                        }
                    }
                    if (next != null) {
                        String joined = startsWord(cap.text(), next.text())
                                ? cap.text() + next.text() : cap.text() + " " + next.text();
                        target.words.set(target.words.indexOf(next),
                                new Word(cap.x0(), next.x1(), next.y(), next.size(), joined));
                        line.words.remove(i);
                        i--;
                        break;
                    }
                }
            }
        }
        lines.removeIf(line -> line.words.isEmpty());
        for (Line line : lines) {
            line.size = 0;
            for (Word word : line.words) {
                line.size = Math.max(line.size, word.size());
            }
        }
    }

    /** "A" + "chieving" is one word; "A" + "major" is two ("A" and "I" are words of their own). */
    private static boolean startsWord(String letter, String rest) {
        boolean ownWord = letter.equals("A") || letter.equals("I") || letter.equals("O");
        return !ownWord || !rest.isEmpty() && !Character.isLowerCase(rest.charAt(0));
    }

    private static List<Word> words(List<Glyph> lineGlyphs) {
        List<Glyph> glyphs = new ArrayList<>();
        List<Glyph> spaces = new ArrayList<>();
        for (Glyph glyph : lineGlyphs) {
            (glyph.blank() ? spaces : glyphs).add(glyph);
        }
        glyphs.sort(Comparator.comparingDouble(Glyph::x0));
        List<Word> words = new ArrayList<>();
        List<Glyph> word = new ArrayList<>();
        Glyph previous = null;
        for (Glyph glyph : glyphs) {
            if (previous != null
                    && (glyph.x0() - previous.x1() > WORD_GAP_EM * Math.min(glyph.size(), previous.size())
                    || spaceBetween(spaces, previous, glyph)
                    || Math.max(glyph.size(), previous.size()) >= DROP_CAP_RATIO * Math.min(glyph.size(), previous.size()))) {
                flushWord(word, words);
            }
            word.add(glyph);
            previous = glyph;
        }
        flushWord(word, words);
        return words;
    }

    /**
     * A space glyph drawn after {@code previous} and before {@code next}. A space that overlaps a glyph (the wide
     * space after a drop cap reaching into the next line) separates nothing.
     */
    private static boolean spaceBetween(List<Glyph> spaces, Glyph previous, Glyph next) {
        for (Glyph space : spaces) {
            if (space.x0() >= previous.x1() - 0.5f && space.x0() < next.x0()) {
                return true;
            }
        }
        return false;
    }

    private static void flushWord(List<Glyph> glyphs, List<Word> out) {
        if (glyphs.isEmpty()) {
            return;
        }
        StringBuilder text = new StringBuilder();
        float y = 0;
        float size = 0;
        for (Glyph glyph : glyphs) {
            text.append(glyph.text());
            y += glyph.y();
            size = Math.max(size, glyph.size());
        }
        String value = text.toString().strip();
        if (!value.isEmpty()) {
            out.add(new Word(glyphs.get(0).x0(), glyphs.get(glyphs.size() - 1).x1(), y / glyphs.size(), size, value));
        }
        glyphs.clear();
    }

    /**
     * "S t r u c t u r e" (letters drawn with wide spacing) becomes "Structure". A run needs at least three
     * one-letter tokens; it is split into words where a gap is clearly wider than the letter spacing.
     */
    static List<Word> collapseLetterSpacing(List<Word> words) {
        List<Word> out = new ArrayList<>();
        int i = 0;
        while (i < words.size()) {
            int end = i;
            while (end + 1 < words.size() && words.get(end).text().length() <= 2
                    && words.get(end + 1).text().length() <= 2
                    && words.get(end + 1).x0() - words.get(end).x1()
                    <= LETTER_SPACING_MAX_EM * words.get(end).size()) {
                end++;
            }
            int singles = 0;
            for (int k = i; k <= end; k++) {
                if (words.get(k).text().length() == 1) {
                    singles++;
                }
            }
            if (end - i + 1 >= 3 && singles >= 3 && singles >= 0.6f * (end - i + 1)) {
                List<Float> gaps = new ArrayList<>();
                for (int k = i; k < end; k++) {
                    gaps.add(words.get(k + 1).x0() - words.get(k).x1());
                }
                float letterGap = median(gaps);
                float wordGap = Math.max(1.8f * letterGap, letterGap + 0.15f * words.get(i).size());
                int start = i;
                for (int k = i; k <= end; k++) {
                    boolean last = k == end;
                    if (last || words.get(k + 1).x0() - words.get(k).x1() > wordGap) {
                        out.add(merge(words.subList(start, k + 1)));
                        start = k + 1;
                    }
                }
                i = end + 1;
            } else {
                out.add(words.get(i));
                i++;
            }
        }
        return out;
    }

    private static Word merge(List<Word> parts) {
        StringBuilder text = new StringBuilder();
        float y = 0;
        float size = 0;
        for (Word part : parts) {
            text.append(part.text());
            y += part.y();
            size = Math.max(size, part.size());
        }
        return new Word(parts.get(0).x0(), parts.get(parts.size() - 1).x1(), y / parts.size(), size, text.toString());
    }

    /** The top-most / bottom-most line, when far from the rest, is a running header/footer or page number. */
    private static void pinIsolatedEdgeLines(List<Line> lines, float size) {
        if (lines.size() < MIN_LINES) {
            return;
        }
        float leading = leading(lines, size);
        Line first = lines.get(0);
        Line last = lines.get(lines.size() - 1);
        if (lines.get(1).y - first.y > ISOLATED_EDGE_GAP * leading) {
            first.pinned = true;
        }
        if (last.y - lines.get(lines.size() - 2).y > ISOLATED_EDGE_GAP * leading) {
            last.pinned = true;
        }
    }

    private static float leading(List<Line> lines, float size) {
        List<Float> gaps = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            float gap = lines.get(i).y - lines.get(i - 1).y;
            if (gap > 0.3f * size) {
                gaps.add(gap);
            }
        }
        return gaps.isEmpty() ? 1.2f * size : median(gaps);
    }

    // ---- ruled tables ----

    private Result analyzeWithTables(List<Line> lines, List<RulingTableDetector.Table> tables, float size,
                                     Map<Float, List<Glyph>> rotated) {
        Set<Word> consumed = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Part> tableParts = new ArrayList<>();
        int maxColumns = 1;
        for (RulingTableDetector.Table table : tables) {
            List<Word> inside = new ArrayList<>();
            for (Line line : lines) {
                for (Word word : line.words) {
                    if (!consumed.contains(word) && word.cx() > table.x0() && word.cx() < table.x1()
                            && word.cy() > table.y0() && word.cy() < table.y1()) {
                        inside.add(word);
                    }
                }
            }
            List<Float> topSeparators = firstRowSeparators(table);
            List<Line> headerLines = topSeparators.isEmpty()
                    ? List.of() : captureHeader(table, lines, consumed, topSeparators);
            List<Float> extra = virtualSeparators(headerLines, topSeparators, inside);
            TableText body = renderGrid(table, inside, size, extra);
            if (body == null) {
                continue; // a frame around text, not a table
            }
            consumed.addAll(inside);
            HeaderText header = headerLines.isEmpty()
                    ? null : renderHeader(headerLines, withExtra(topSeparators, extra), size);
            String text = body.text();
            float top = table.y0();
            if (header != null) {
                consumed.addAll(header.words());
                text = header.text() + "\n" + text;
                top = header.top();
            }
            tableParts.add(new Part(top, text));
            maxColumns = Math.max(maxColumns, body.columns());
        }
        if (tableParts.isEmpty()) {
            return null;
        }

        // the remaining text, split into the regions above, between and below the tables
        List<List<Line>> regions = new ArrayList<>();
        for (int i = 0; i <= tableParts.size(); i++) {
            regions.add(new ArrayList<>());
        }
        for (Line line : lines) {
            List<Word> rest = new ArrayList<>();
            for (Word word : line.words) {
                if (!consumed.contains(word)) {
                    rest.add(word);
                }
            }
            if (rest.isEmpty()) {
                continue;
            }
            Line copy = new Line(line.y, line.size, rest);
            copy.pinned = line.pinned;
            int index = 0;
            while (index < tableParts.size() && tableParts.get(index).y() <= line.y) {
                index++;
            }
            regions.get(index).add(copy);
        }

        StringBuilder out = new StringBuilder();
        for (int i = 0; i < regions.size(); i++) {
            List<Line> regionLines = regions.get(i);
            if (!regionLines.isEmpty()) {
                Region region = layoutRegion(regionLines, size);
                String text = region.kind() == Kind.SINGLE_COLUMN ? renderPlain(regionLines, size) : region.text();
                appendBlock(out, text);
            }
            if (i < tableParts.size()) {
                appendBlock(out, tableParts.get(i).text());
            }
        }
        return new Result(Kind.RULED_TABLE, maxColumns, withRotated(out.toString().strip(), rotated));
    }

    private record TableText(String text, int columns) { }

    private record HeaderText(String text, float top, List<Word> words) { }

    /**
     * One line per table row. Rows are the bands between full-width horizontal borders (a partial border marks a
     * cell spanning several rows, so the bands it separates stay one row); cells are bounded by the vertical borders
     * that cross the row.
     */
    private static TableText renderGrid(RulingTableDetector.Table table, List<Word> words, float size,
                                        List<Float> extraSeparators) {
        List<Float> ys = RulingTableDetector.cluster(table.horizontals().stream()
                .map(RulingTableDetector.HSeg::y).toList());
        if (ys.size() < 2 || words.isEmpty()) {
            return null;
        }
        List<float[]> rows = new ArrayList<>();
        float start = ys.get(0);
        for (int i = 1; i < ys.size(); i++) {
            float y = ys.get(i);
            if (i == ys.size() - 1 || RulingTableDetector.horizontalCoverage(table, y) >= TABLE_ROW_COVERAGE) {
                rows.add(new float[]{start, y});
                start = y;
            }
        }

        StringBuilder out = new StringBuilder();
        int maxColumns = 1;
        int multiCellRows = 0;
        for (float[] row : rows) {
            List<Word> rowWords = new ArrayList<>();
            for (Word word : words) {
                if (word.cy() > row[0] && word.cy() <= row[1]) {
                    rowWords.add(word);
                }
            }
            if (rowWords.isEmpty()) {
                continue;
            }
            List<Float> separators = withExtra(separators(table, row[0], row[1]), extraSeparators);
            List<List<Word>> cells = new ArrayList<>();
            for (int c = 0; c <= separators.size(); c++) {
                cells.add(new ArrayList<>());
            }
            for (Word word : rowWords) {
                cells.get(cellIndex(word.cx(), separators)).add(word);
            }
            List<String> texts = new ArrayList<>();
            int nonEmpty = 0;
            for (List<Word> cell : cells) {
                String text = cellText(cell, size);
                texts.add(text);
                if (!text.isEmpty()) {
                    nonEmpty++;
                }
            }
            String rowText;
            if (nonEmpty <= 1) {
                rowText = String.join("", texts);
            } else {
                rowText = String.join(" | ", texts).strip();
                multiCellRows++;
            }
            maxColumns = Math.max(maxColumns, cells.size());
            out.append(rowText).append('\n');
        }
        if (multiCellRows == 0) {
            return null;
        }
        return new TableText(out.toString().strip(), maxColumns);
    }

    /** x positions of the interior vertical borders that cross most of the row. */
    private static List<Float> separators(RulingTableDetector.Table table, float top, float bottom) {
        float height = bottom - top;
        List<Float> xs = new ArrayList<>();
        for (RulingTableDetector.VSeg v : table.verticals()) {
            float overlap = Math.min(v.y1(), bottom) - Math.max(v.y0(), top);
            if (v.x() > table.x0() + MIN_CELL_WIDTH && v.x() < table.x1() - MIN_CELL_WIDTH
                    && overlap >= 0.5f * height) {
                xs.add(v.x());
            }
        }
        // borders closer than a cell can be wide are one double border
        List<Float> separators = new ArrayList<>();
        for (float x : RulingTableDetector.cluster(xs)) {
            if (separators.isEmpty() || x - separators.get(separators.size() - 1) >= MIN_CELL_WIDTH) {
                separators.add(x);
            }
        }
        return separators;
    }

    private static int cellIndex(float x, List<Float> separators) {
        int index = 0;
        for (float separator : separators) {
            if (x > separator) {
                index++;
            }
        }
        return index;
    }

    /** The cell's lines in reading order, joined with spaces (a word split by a line-end hyphen is rejoined). */
    private static String cellText(List<Word> cell, float size) {
        if (cell.isEmpty()) {
            return "";
        }
        List<Word> sorted = new ArrayList<>(cell);
        sorted.sort(Comparator.comparingDouble(Word::y));
        List<List<Word>> lines = new ArrayList<>();
        List<Word> current = null;
        float anchor = 0;
        for (Word word : sorted) {
            if (current == null || Math.abs(word.y() - anchor) > 0.5f * Math.max(size, word.size())) {
                current = new ArrayList<>();
                lines.add(current);
                anchor = word.y();
            }
            current.add(word);
        }
        StringBuilder out = new StringBuilder();
        for (List<Word> line : lines) {
            line.sort(Comparator.comparingDouble(Word::x0));
            StringBuilder text = new StringBuilder();
            for (Word word : line) {
                if (!text.isEmpty()) {
                    text.append(' ');
                }
                text.append(word.text());
            }
            appendWrapped(out, text.toString());
        }
        return out.toString().strip();
    }

    /** Appends a wrapped line: "micro-" + "finance" gives "microfinance", "e-" + "mail" keeps "e-mail". */
    private static void appendWrapped(StringBuilder out, String next) {
        int n = out.length();
        if (n == 0) {
            out.append(next);
            return;
        }
        boolean hyphen = n >= 2 && out.charAt(n - 1) == '-' && Character.isLetter(out.charAt(n - 2))
                && !next.isEmpty() && Character.isLowerCase(next.charAt(0));
        if (hyphen) {
            int letters = 0;
            for (int k = n - 2; k >= 0 && Character.isLetter(out.charAt(k)); k--) {
                letters++;
            }
            if (letters >= 3) {
                out.setLength(n - 1);
            }
            out.append(next);
        } else {
            out.append(' ').append(next);
        }
    }

    /** Interior vertical borders of the table's first row that contains any. */
    private static List<Float> firstRowSeparators(RulingTableDetector.Table table) {
        List<Float> ys = RulingTableDetector.cluster(table.horizontals().stream()
                .map(RulingTableDetector.HSeg::y).toList());
        List<Float> separators = List.of();
        for (int i = 1; i < ys.size() && separators.isEmpty(); i++) {
            separators = separators(table, ys.get(0), ys.get(i));
        }
        return separators;
    }

    /**
     * Column titles drawn just above the grid (outside its borders), e.g. in a separate box: the lines directly
     * above the table whose words fall into the table's columns. Empty when there is no such header row.
     */
    private static List<Line> captureHeader(RulingTableDetector.Table table, List<Line> lines, Set<Word> consumed,
                                            List<Float> separators) {
        List<Line> captured = new ArrayList<>();
        float below = Float.NaN;
        for (int i = lines.size() - 1; i >= 0 && captured.size() < MAX_TABLE_HEADER_LINES; i--) {
            Line line = lines.get(i);
            if (line.y - 0.3f * line.size >= table.y0()) {
                continue; // inside or below the table
            }
            float gap = Float.isNaN(below) ? table.y0() - (line.y - 0.3f * line.size) : below - line.y;
            if (gap > TABLE_HEADER_GAP_EM * line.size || line.pinned) {
                break;
            }
            List<Word> free = line.words.stream().filter(word -> !consumed.contains(word)).toList();
            if (free.isEmpty() || !fitsColumns(free, table, separators)) {
                break;
            }
            captured.add(0, new Line(line.y, line.size, new ArrayList<>(free)));
            below = line.y - line.size;
        }
        boolean hasHeaderRow = captured.stream().anyMatch(line -> cellsUsed(line.words, separators) >= 2);
        return hasHeaderRow ? captured : List.of();
    }

    private static boolean fitsColumns(List<Word> words, RulingTableDetector.Table table, List<Float> separators) {
        for (Word word : words) {
            if (word.x1() < table.x0() - 2f || word.x0() > table.x1() + 2f) {
                return false;
            }
            for (float separator : separators) {
                if (word.x0() < separator - STRADDLE && word.x1() > separator + STRADDLE) {
                    return false;
                }
            }
        }
        // titles of neighbouring columns are apart; a sentence over the table only has ordinary word spacing
        List<Word> sorted = new ArrayList<>(words);
        sorted.sort(Comparator.comparingDouble(Word::x0));
        for (int i = 1; i < sorted.size(); i++) {
            Word previous = sorted.get(i - 1);
            Word word = sorted.get(i);
            if (cellIndex(previous.cx(), separators) != cellIndex(word.cx(), separators)
                    && word.x0() - previous.x1() < HEADER_CELL_GAP_EM * word.size()) {
                return false;
            }
        }
        return true;
    }

    /**
     * A border missing from the drawing: two titles in one header cell, separated by a wide gap that no word of the
     * table body crosses, are two columns.
     */
    private static List<Float> virtualSeparators(List<Line> header, List<Float> separators, List<Word> body) {
        List<Float> extra = new ArrayList<>();
        if (header.isEmpty()) {
            return extra;
        }
        List<List<Word>> cells = new ArrayList<>();
        for (int c = 0; c <= separators.size(); c++) {
            cells.add(new ArrayList<>());
        }
        for (Line line : header) {
            if (cellsUsed(line.words, separators) >= 2) {
                for (Word word : line.words) {
                    cells.get(cellIndex(word.cx(), separators)).add(word);
                }
            }
        }
        for (List<Word> cell : cells) {
            List<Word> sorted = new ArrayList<>(cell);
            sorted.sort(Comparator.comparingDouble(Word::x0));
            float right = -Float.MAX_VALUE;
            for (int i = 0; i < sorted.size(); i++) {
                Word word = sorted.get(i);
                if (i > 0 && word.x0() - right >= VIRTUAL_COLUMN_GAP_EM * word.size()) {
                    float x = clearBodyGap(body, right, word.x0());
                    if (!Float.isNaN(x)) {
                        extra.add(x);
                    }
                }
                right = Math.max(right, word.x1());
            }
        }
        return extra;
    }

    /**
     * Middle of the widest strip between {@code from} and {@code to} that no body word covers, provided the body
     * has text right next to it on both sides; NaN when there is none.
     */
    private static float clearBodyGap(List<Word> body, float from, float to) {
        List<float[]> covered = new ArrayList<>();
        for (Word word : body) {
            if (word.x1() > from && word.x0() < to) {
                covered.add(new float[]{word.x0(), word.x1()});
            }
        }
        covered.sort(Comparator.comparingDouble(span -> span[0]));
        float bestStart = Float.NaN;
        float bestWidth = 0;
        float cursor = from;
        for (float[] span : covered) {
            if (span[0] - cursor > bestWidth) {
                bestWidth = span[0] - cursor;
                bestStart = cursor;
            }
            cursor = Math.max(cursor, span[1]);
        }
        if (to - cursor > bestWidth) {
            bestWidth = to - cursor;
            bestStart = cursor;
        }
        if (Float.isNaN(bestStart) || bestWidth < MIN_VIRTUAL_GUTTER) {
            return Float.NaN;
        }
        float x = bestStart + bestWidth / 2;
        // the body has text on both sides, under the gap between the two titles
        boolean left = false;
        boolean right = false;
        for (Word word : body) {
            left |= word.x1() <= x && word.x1() >= from - MAX_VIRTUAL_GUTTER_REACH;
            right |= word.x0() >= x && word.x0() <= to + MAX_VIRTUAL_GUTTER_REACH;
        }
        return left && right ? x : Float.NaN;
    }

    private static List<Float> withExtra(List<Float> separators, List<Float> extra) {
        if (extra.isEmpty()) {
            return separators;
        }
        List<Float> all = new ArrayList<>(separators);
        for (float x : extra) {
            if (all.stream().noneMatch(s -> Math.abs(s - x) < 3f)) {
                all.add(x);
            }
        }
        all.sort(Float::compare);
        return all;
    }

    private static HeaderText renderHeader(List<Line> captured, List<Float> separators, float size) {
        StringBuilder out = new StringBuilder();
        List<Word> used = new ArrayList<>();
        List<List<Word>> headerCells = null;
        for (Line line : captured) {
            used.addAll(line.words);
            if (cellsUsed(line.words, separators) >= 2) {
                if (headerCells == null) {
                    headerCells = new ArrayList<>();
                    for (int c = 0; c <= separators.size(); c++) {
                        headerCells.add(new ArrayList<>());
                    }
                }
                for (Word word : line.words) {
                    headerCells.get(cellIndex(word.cx(), separators)).add(word);
                }
            } else {
                if (headerCells != null) {
                    out.append(headerRow(headerCells, size)).append('\n');
                    headerCells = null;
                }
                out.append(joinWords(line.words)).append('\n');
            }
        }
        if (headerCells != null) {
            out.append(headerRow(headerCells, size)).append('\n');
        }
        return new HeaderText(out.toString().strip(), captured.get(0).y - captured.get(0).size, used);
    }

    private static String headerRow(List<List<Word>> cells, float size) {
        List<String> texts = new ArrayList<>();
        for (List<Word> cell : cells) {
            texts.add(cellText(cell, size));
        }
        return String.join(" | ", texts).strip();
    }

    private static int cellsUsed(List<Word> words, List<Float> separators) {
        Set<Integer> cells = new HashSet<>();
        for (Word word : words) {
            cells.add(cellIndex(word.cx(), separators));
        }
        return cells.size();
    }

    // ---- columns ----

    /** Column analysis of a set of lines (a page or the text between two tables). */
    private static Region layoutRegion(List<Line> lines, float size) {
        List<Line> flowing = lines.stream().filter(line -> !line.pinned).toList();
        if (flowing.size() < MIN_LINES) {
            return new Region(Kind.SINGLE_COLUMN, 1, null);
        }
        float minX = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        for (Line line : flowing) {
            for (Word word : line.words) {
                minX = Math.min(minX, word.x0());
                maxX = Math.max(maxX, word.x1());
            }
        }

        List<Line> core = withoutWideEdgeRuns(flowing, minX, maxX, size);
        List<Gutter> gutters = findGutters(core, minX, maxX, size);
        pruneGutters(gutters, core, minX, maxX, size);
        if (gutters.isEmpty()) {
            return new Region(Kind.SINGLE_COLUMN, 1, null);
        }

        boolean[] crossing = new boolean[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            crossing[i] = lines.get(i).pinned || crosses(lines.get(i), gutters, MIN_GUTTER_EM * size);
        }

        int columns = gutters.size() + 1;
        List<Integer> main = new ArrayList<>();
        for (int column = 0; column < columns; column++) {
            boolean edge = column == 0 || column == columns - 1;
            if (!(edge && isSidebar(lines, gutters, column, minX, maxX))) {
                main.add(column);
            }
        }
        // a title in a larger font at the top spans the columns even when it is too short to cross a gutter
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            boolean oneColumn = line.words.stream().map(w -> columnOf(w, gutters)).distinct().count() == 1;
            if (line.size >= TITLE_SIZE_RATIO * size && oneColumn) {
                crossing[i] = true;
            } else if (!crossing[i] && line.words.stream().anyMatch(w -> main.contains(columnOf(w, gutters)))) {
                break;
            }
        }
        boolean textColumns = main.size() == 1
                || (main.size() >= 2
                && minFill(lines, crossing, gutters, main, minX, maxX) >= TEXT_FILL_THRESHOLD
                && minMedianWordsPerLine(lines, crossing, gutters, main) >= MIN_TEXT_WORDS_PER_LINE);
        if (textColumns) {
            return new Region(columns == 2 ? Kind.TWO_COLUMN_TEXT : Kind.MULTI_COLUMN_TEXT, columns,
                    renderColumns(lines, crossing, gutters, columns, size));
        }
        return new Region(Kind.TABLE, columns, renderTable(lines, crossing, gutters, columns));
    }

    /**
     * The lines between a leading run of full-width lines (titles) and a trailing one (footnotes). Those runs span the
     * column gutters by nature; counting them could hide the columns of a page with a long title and many footnotes.
     */
    private static List<Line> withoutWideEdgeRuns(List<Line> lines, float minX, float maxX, float size) {
        // a run is made of lines with no gutter-wide gap; it counts only if one of its lines is really wide
        int start = 0;
        int lastWide = -1;
        while (start < lines.size() && !hasGap(lines.get(start), size)) {
            if (isWide(lines.get(start), minX, maxX, size)) {
                lastWide = start;
            }
            start++;
        }
        start = lastWide + 1;
        int end = lines.size();
        int firstWide = lines.size();
        while (end > start && !hasGap(lines.get(end - 1), size)) {
            if (isWide(lines.get(end - 1), minX, maxX, size)) {
                firstWide = end - 1;
            }
            end--;
        }
        end = Math.max(start, firstWide);
        List<Line> core = lines.subList(start, end);
        return core.size() >= MIN_LINES ? core : lines;
    }

    private static boolean hasGap(Line line, float size) {
        List<Word> words = new ArrayList<>(line.words);
        words.sort(Comparator.comparingDouble(Word::x0));
        for (int i = 1; i < words.size(); i++) {
            if (words.get(i).x0() - words.get(i - 1).x1() >= MIN_GUTTER_EM * size) {
                return true;
            }
        }
        return false;
    }

    /** A title-size line, or one running over most of the width with no gap that could be a gutter. */
    private static boolean isWide(Line line, float minX, float maxX, float size) {
        if (hasGap(line, size)) {
            return false;
        }
        if (line.size >= TITLE_SIZE_RATIO * size) {
            return true;
        }
        float x0 = Float.MAX_VALUE;
        float x1 = -Float.MAX_VALUE;
        for (Word word : line.words) {
            x0 = Math.min(x0, word.x0());
            x1 = Math.max(x1, word.x1());
        }
        return x1 - x0 >= WIDE_LINE_SHARE * (maxX - minX);
    }

    private static List<Gutter> findGutters(List<Line> lines, float minX, float maxX, float size) {
        int width = (int) Math.ceil(maxX - minX) + 2;
        int[] coveredLines = new int[width];
        for (Line line : lines) {
            int[] diff = new int[width + 1];
            for (Word word : line.words) {
                int start = Math.max(0, (int) Math.floor(word.x0() - minX));
                int end = Math.min((int) Math.ceil(word.x1() - minX), width);
                if (start < end) {
                    diff[start]++;
                    diff[end]--;
                }
            }
            int active = 0;
            for (int x = 0; x < width; x++) {
                active += diff[x];
                if (active > 0) {
                    coveredLines[x]++;
                }
            }
        }

        int allowed = (int) Math.floor(CROSSING_LINES_FRACTION * lines.size());
        float minWidth = MIN_GUTTER_EM * size;
        List<Gutter> gutters = new ArrayList<>();
        int x = 0;
        while (x < width) {
            if (coveredLines[x] > allowed) {
                x++;
                continue;
            }
            int start = x;
            while (x < width && coveredLines[x] <= allowed) {
                x++;
            }
            if (start > 0 && x < width && x - start >= minWidth) {
                gutters.add(new Gutter(minX + start, minX + x));
            } else if (start == 0 && x < width) {
                // a short side bar has fewer lines than "allowed": look for the empty strip that separates it
                int[] strip = emptyStrip(coveredLines, 0, x, minWidth);
                if (strip != null) {
                    gutters.add(new Gutter(minX + strip[0], minX + x));
                }
            } else if (start > 0 && x == width) {
                int[] strip = emptyStrip(coveredLines, start, width, minWidth);
                if (strip != null) {
                    gutters.add(new Gutter(minX + start, minX + strip[1]));
                }
            }
        }
        return gutters;
    }

    /** The widest run of x with no text at all inside [from, to), not touching the page edge; null if too narrow. */
    private static int[] emptyStrip(int[] coveredLines, int from, int to, float minWidth) {
        int[] best = null;
        int x = from;
        while (x < to) {
            if (coveredLines[x] > 0) {
                x++;
                continue;
            }
            int start = x;
            while (x < to && coveredLines[x] == 0) {
                x++;
            }
            boolean inner = start > 0 && x < coveredLines.length;
            if (inner && x - start >= minWidth && (best == null || x - start > best[1] - best[0])) {
                best = new int[]{start, x};
            }
        }
        return best;
    }

    /**
     * Drops gutters that do not separate real columns: a column that is too narrow, or present on too few lines.
     * A side bar (an outer column whose lines do not line up with the main text) is kept even when it is short.
     */
    private static void pruneGutters(List<Gutter> gutters, List<Line> lines,
                                     float minX, float maxX, float size) {
        boolean changed = true;
        while (changed && !gutters.isEmpty()) {
            changed = false;
            List<Column> columns = columns(gutters, minX, maxX);
            for (int i = 0; i < columns.size(); i++) {
                Column column = columns.get(i);
                boolean narrow = column.end() - column.start() < MIN_COLUMN_EM * size;
                boolean sparse = share(lines, gutters, i) < MIN_COLUMN_LINE_SHARE;
                boolean edge = i == 0 || i == columns.size() - 1;
                if (narrow || (sparse && !(edge && isSidebar(lines, gutters, i, minX, maxX)))) {
                    gutters.remove(Math.min(i, gutters.size() - 1));
                    changed = true;
                    break;
                }
            }
        }
    }

    /** Most lines of the column have no other column's text on the same baseline (unlike list markers or cells). */
    private static boolean isSidebar(List<Line> lines, List<Gutter> gutters, int column, float minX, float maxX) {
        List<Column> columns = columns(gutters, minX, maxX);
        float widest = 0;
        for (int i = 0; i < columns.size(); i++) {
            if (i != column) {
                widest = Math.max(widest, columns.get(i).end() - columns.get(i).start());
            }
        }
        Column self = columns.get(column);
        if (self.end() - self.start() > SIDEBAR_MAX_WIDTH * widest) {
            return false; // a side bar is narrower than the main text
        }
        int present = 0;
        int aligned = 0;
        for (Line line : lines) {
            if (line.pinned) {
                continue;
            }
            List<Word> inColumn = new ArrayList<>();
            List<Word> others = new ArrayList<>();
            for (Word word : line.words) {
                (columnOf(word, gutters) == column ? inColumn : others).add(word);
            }
            if (inColumn.isEmpty()) {
                continue;
            }
            present++;
            boolean sameBaseline = false;
            for (Word a : inColumn) {
                for (Word b : others) {
                    if (Math.abs(a.y() - b.y()) < SAME_BASELINE) {
                        sameBaseline = true;
                    }
                }
            }
            if (sameBaseline) {
                aligned++;
            }
        }
        return present >= 2 && aligned < SIDEBAR_MAX_ALIGNED * present;
    }

    private static List<Column> columns(List<Gutter> gutters, float minX, float maxX) {
        List<Column> columns = new ArrayList<>();
        float start = minX;
        for (Gutter gutter : gutters) {
            columns.add(new Column(start, gutter.start()));
            start = gutter.end();
        }
        columns.add(new Column(start, maxX));
        return columns;
    }

    private static int columnOf(Word word, List<Gutter> gutters) {
        float center = word.cx();
        int index = 0;
        for (Gutter gutter : gutters) {
            if (gutter.mid() < center) {
                index++;
            }
        }
        return index;
    }

    private static float share(List<Line> lines, List<Gutter> gutters, int column) {
        int count = 0;
        for (Line line : lines) {
            for (Word word : line.words) {
                if (columnOf(word, gutters) == column) {
                    count++;
                    break;
                }
            }
        }
        return (float) count / lines.size();
    }

    private static boolean crosses(Line line, List<Gutter> gutters, float minGap) {
        for (Gutter gutter : gutters) {
            float mid = gutter.mid();
            for (int i = 0; i < line.words.size(); i++) {
                Word word = line.words.get(i);
                if (word.x0() < mid && word.x1() > mid) {
                    return true;
                }
                if (i + 1 < line.words.size()) {
                    Word next = line.words.get(i + 1);
                    if (word.x1() <= mid && next.x0() >= mid && next.x0() - word.x1() < minGap) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static float minFill(List<Line> lines, boolean[] crossing,
                                 List<Gutter> gutters, List<Integer> columnIndexes, float minX, float maxX) {
        float min = 1f;
        List<Column> regions = columns(gutters, minX, maxX);
        for (int column : columnIndexes) {
            List<Float> spans = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                if (crossing[i]) {
                    continue;
                }
                float first = Float.NaN;
                float last = Float.NaN;
                for (Word word : lines.get(i).words) {
                    if (columnOf(word, gutters) == column) {
                        if (Float.isNaN(first)) {
                            first = word.x0();
                        }
                        last = word.x1();
                    }
                }
                if (!Float.isNaN(first)) {
                    spans.add(last - first);
                }
            }
            if (!spans.isEmpty()) {
                float columnWidth = regions.get(column).end() - regions.get(column).start();
                if (columnWidth > 0) {
                    min = Math.min(min, median(spans) / columnWidth);
                }
            }
        }
        return min;
    }

    private static float minMedianWordsPerLine(List<Line> lines, boolean[] crossing,
                                               List<Gutter> gutters, List<Integer> columnIndexes) {
        float min = Float.MAX_VALUE;
        for (int column : columnIndexes) {
            List<Float> wordCounts = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                if (crossing[i]) {
                    continue;
                }
                String text = join(lines.get(i).words, gutters, column).strip();
                if (!text.isEmpty()) {
                    wordCounts.add((float) text.split("\\s+").length);
                }
            }
            if (wordCounts.isEmpty()) {
                return 0f;
            }
            min = Math.min(min, median(wordCounts));
        }
        return min;
    }

    /** A table without borders: one physical line per row, cells separated by " | ". */
    private static String renderTable(List<Line> lines, boolean[] crossing,
                                      List<Gutter> gutters, int columns) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            if (crossing[i]) {
                out.append(join(line.words, gutters, -1)).append('\n');
                continue;
            }
            List<String> cells = new ArrayList<>();
            for (int column = 0; column < columns; column++) {
                cells.add(join(line.words, gutters, column));
            }
            out.append(String.join(" | ", cells)).append('\n');
        }
        return out.toString().strip();
    }

    /** Writes lines, starting a paragraph on a large vertical gap or when the reading position moves up. */
    private static final class Emitter {
        final StringBuilder out = new StringBuilder();
        final float leading;
        float lastY = Float.NaN;

        Emitter(float leading) {
            this.leading = leading;
        }

        void line(String text, float y) {
            if (text.isBlank()) {
                return;
            }
            if (!Float.isNaN(lastY) && (y < lastY - SAME_BASELINE || y - lastY > PARAGRAPH_GAP * leading)) {
                blankLine(out);
            }
            out.append(text).append('\n');
            lastY = y;
        }

        String text() {
            return out.toString().strip();
        }
    }

    private static String renderColumns(List<Line> lines, boolean[] crossing, List<Gutter> gutters,
                                        int columns, float size) {
        // leading measured inside each column, so an interleaved side bar does not shrink it
        List<Float> gaps = new ArrayList<>();
        for (int column = 0; column < columns; column++) {
            float previous = Float.NaN;
            for (int i = 0; i < lines.size(); i++) {
                if (crossing[i] || join(lines.get(i).words, gutters, column).isBlank()) {
                    continue;
                }
                float gap = lines.get(i).y - previous;
                if (!Float.isNaN(previous) && gap > 0.3f * size) {
                    gaps.add(gap);
                }
                previous = lines.get(i).y;
            }
        }
        Emitter emitter = new Emitter(gaps.isEmpty() ? 1.2f * size : median(gaps));

        List<Line> block = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (crossing[i]) {
                flushBlock(emitter, block, gutters, columns);
                block.clear();
                emitter.line(join(lines.get(i).words, gutters, -1), lines.get(i).y);
            } else {
                block.add(lines.get(i));
            }
        }
        flushBlock(emitter, block, gutters, columns);
        return emitter.text();
    }

    private static void flushBlock(Emitter emitter, List<Line> block, List<Gutter> gutters, int columns) {
        for (int column = 0; column < columns; column++) {
            for (Line line : block) {
                emitter.line(join(line.words, gutters, column), line.y);
            }
        }
    }

    private static String renderPlain(List<Line> lines, float size) {
        Emitter emitter = new Emitter(leading(lines, size));
        for (Line line : lines) {
            emitter.line(joinWords(line.words), line.y);
        }
        return emitter.text();
    }

    /** Rotated text (e.g. a vertical title in the margin) is put after the page text, as its own paragraph. */
    private static String withRotated(String text, Map<Float, List<Glyph>> rotated) {
        StringBuilder out = new StringBuilder(text == null ? "" : text);
        for (List<Glyph> glyphs : rotated.values()) {
            for (Line line : buildLines(glyphs)) {
                appendBlock(out, joinWords(line.words));
            }
        }
        return out.toString().strip();
    }

    private static void appendBlock(StringBuilder out, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        blankLine(out);
        out.append(text.strip()).append('\n');
    }

    private static void blankLine(StringBuilder out) {
        int length = out.length();
        if (length == 0) {
            return;
        }
        if (out.charAt(length - 1) != '\n') {
            out.append('\n');
        }
        if (out.length() > 1 && out.charAt(out.length() - 2) != '\n') {
            out.append('\n');
        }
    }

    private static String joinWords(List<Word> words) {
        List<Word> sorted = new ArrayList<>(words);
        sorted.sort(Comparator.comparingDouble(Word::x0));
        return join(sorted, List.of(), -1);
    }

    private static String join(List<Word> words, List<Gutter> gutters, int column) {
        List<String> parts = new ArrayList<>();
        for (Word word : words) {
            if (column < 0 || columnOf(word, gutters) == column) {
                parts.add(word.text());
            }
        }
        return String.join(" ", parts);
    }

    private static float median(List<Float> values) {
        if (values.isEmpty()) {
            return 0f;
        }
        List<Float> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }
}
