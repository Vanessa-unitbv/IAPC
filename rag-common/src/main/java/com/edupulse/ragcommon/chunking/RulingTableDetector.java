package com.edupulse.ragcommon.chunking;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Finds tables drawn with ruling lines (cell borders), from the page's vector graphics.
 *
 * <p>Borders appear in PDFs either as stroked lines/rectangles or as very thin filled rectangles; both are turned
 * into horizontal and vertical segments in the same top-down coordinate space as {@code TextPosition#getYDirAdj()}.
 * Segments that touch each other form a grid; a grid with at least one interior vertical separator and two
 * horizontal lines is reported as a table. Single boxes (page frames, call-out boxes) are not tables.
 */
final class RulingTableDetector {

    /** Horizontal segment at {@code y}, from {@code x0} to {@code x1}. */
    record HSeg(float y, float x0, float x1) { }

    /** Vertical segment at {@code x}, from {@code y0} (top) to {@code y1} (bottom). */
    record VSeg(float x, float y0, float y1) { }

    record Table(float x0, float y0, float x1, float y1, List<HSeg> horizontals, List<VSeg> verticals) {
        float width() {
            return x1 - x0;
        }
    }

    /** Thickness up to which a filled rectangle is a line, not a shaded area. */
    private static final float THIN = 2.5f;
    private static final float MIN_SEGMENT = 2f;
    /** Two segments closer than this are considered to touch. */
    private static final float TOUCH = 2.5f;
    private static final float SAME_LINE = 2f;
    private static final float MIN_TABLE_WIDTH = 50f;
    private static final float MIN_TABLE_HEIGHT = 10f;

    private RulingTableDetector() {
    }

    static List<Table> detect(PDDocument doc, int pageNo) throws IOException {
        PDPage page = doc.getPage(pageNo - 1);
        if (page.getRotation() % 360 != 0) {
            return List.of(); // coordinates would need rotating as well; such pages keep the text-only analysis
        }
        Collector collector = new Collector(page);
        collector.processPage(page);
        return findTables(collector.horizontals, collector.verticals);
    }

    static List<Table> findTables(List<HSeg> rawH, List<VSeg> rawV) {
        List<HSeg> hs = mergeHorizontals(rawH);
        List<VSeg> vs = mergeVerticals(rawV);
        int n = hs.size() + vs.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) {
            parent[i] = i;
        }
        for (int i = 0; i < hs.size(); i++) {
            HSeg h = hs.get(i);
            for (int j = 0; j < vs.size(); j++) {
                VSeg v = vs.get(j);
                if (v.x() >= h.x0() - TOUCH && v.x() <= h.x1() + TOUCH
                        && h.y() >= v.y0() - TOUCH && h.y() <= v.y1() + TOUCH) {
                    union(parent, i, hs.size() + j);
                }
            }
        }

        List<Table> tables = new ArrayList<>();
        boolean[] done = new boolean[n];
        for (int root = 0; root < n; root++) {
            if (done[root] || find(parent, root) != root) {
                continue;
            }
            List<HSeg> h = new ArrayList<>();
            List<VSeg> v = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                if (find(parent, k) == root) {
                    done[k] = true;
                    if (k < hs.size()) {
                        h.add(hs.get(k));
                    } else {
                        v.add(vs.get(k - hs.size()));
                    }
                }
            }
            if (h.isEmpty() || v.isEmpty()) {
                continue;
            }
            float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
            for (HSeg s : h) {
                x0 = Math.min(x0, s.x0());
                x1 = Math.max(x1, s.x1());
                y0 = Math.min(y0, s.y());
                y1 = Math.max(y1, s.y());
            }
            for (VSeg s : v) {
                x0 = Math.min(x0, s.x());
                x1 = Math.max(x1, s.x());
                y0 = Math.min(y0, s.y0());
                y1 = Math.max(y1, s.y1());
            }
            int columnLines = cluster(v.stream().map(VSeg::x).toList()).size();
            int rowLines = cluster(h.stream().map(HSeg::y).toList()).size();
            if (columnLines >= 3 && rowLines >= 2 && x1 - x0 >= MIN_TABLE_WIDTH && y1 - y0 >= MIN_TABLE_HEIGHT) {
                tables.add(new Table(x0, y0, x1, y1, h, v));
            }
        }
        tables.sort(Comparator.comparingDouble(Table::y0));
        return tables;
    }

    /** Distinct positions: sorted values where neighbours closer than {@link #SAME_LINE} are averaged together. */
    static List<Float> cluster(List<Float> values) {
        List<Float> sorted = new ArrayList<>(values);
        sorted.sort(Float::compare);
        List<Float> result = new ArrayList<>();
        float sum = 0;
        int count = 0;
        float last = Float.NaN;
        for (float value : sorted) {
            if (count > 0 && value - last > SAME_LINE) {
                result.add(sum / count);
                sum = 0;
                count = 0;
            }
            sum += value;
            count++;
            last = value;
        }
        if (count > 0) {
            result.add(sum / count);
        }
        return result;
    }

    /** Fraction of the table width covered by horizontal segments lying at {@code y}. */
    static float horizontalCoverage(Table table, float y) {
        List<float[]> spans = new ArrayList<>();
        for (HSeg h : table.horizontals()) {
            if (Math.abs(h.y() - y) <= SAME_LINE) {
                spans.add(new float[]{Math.max(h.x0(), table.x0()), Math.min(h.x1(), table.x1())});
            }
        }
        spans.sort(Comparator.comparingDouble(s -> s[0]));
        float covered = 0;
        float end = table.x0();
        for (float[] span : spans) {
            float start = Math.max(span[0], end);
            if (span[1] > start) {
                covered += span[1] - start;
                end = span[1];
            }
        }
        return table.width() <= 0 ? 0 : covered / table.width();
    }

    private static List<HSeg> mergeHorizontals(List<HSeg> segments) {
        List<HSeg> sorted = new ArrayList<>(segments);
        sorted.sort(Comparator.comparingDouble(HSeg::y).thenComparingDouble(HSeg::x0));
        List<HSeg> merged = new ArrayList<>();
        for (HSeg s : sorted) {
            boolean joined = false;
            for (int i = merged.size() - 1; i >= 0 && s.y() - merged.get(i).y() <= 1f; i--) {
                HSeg m = merged.get(i);
                if (s.x0() <= m.x1() + 1.5f && s.x1() >= m.x0() - 1.5f) {
                    merged.set(i, new HSeg(m.y(), Math.min(m.x0(), s.x0()), Math.max(m.x1(), s.x1())));
                    joined = true;
                    break;
                }
            }
            if (!joined) {
                merged.add(s);
            }
        }
        return merged;
    }

    private static List<VSeg> mergeVerticals(List<VSeg> segments) {
        List<VSeg> sorted = new ArrayList<>(segments);
        sorted.sort(Comparator.comparingDouble(VSeg::x).thenComparingDouble(VSeg::y0));
        List<VSeg> merged = new ArrayList<>();
        for (VSeg s : sorted) {
            boolean joined = false;
            for (int i = merged.size() - 1; i >= 0 && s.x() - merged.get(i).x() <= 1f; i--) {
                VSeg m = merged.get(i);
                if (s.y0() <= m.y1() + 1.5f && s.y1() >= m.y0() - 1.5f) {
                    merged.set(i, new VSeg(m.x(), Math.min(m.y0(), s.y0()), Math.max(m.y1(), s.y1())));
                    joined = true;
                    break;
                }
            }
            if (!joined) {
                merged.add(s);
            }
        }
        return merged;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static void union(int[] parent, int a, int b) {
        parent[find(parent, a)] = find(parent, b);
    }

    /** Collects straight path segments and rectangles; converts them to top-down page coordinates. */
    private static final class Collector extends PDFGraphicsStreamEngine {
        final List<HSeg> horizontals = new ArrayList<>();
        final List<VSeg> verticals = new ArrayList<>();
        private final List<float[]> lines = new ArrayList<>();
        private final List<float[]> rects = new ArrayList<>();
        private final float left;
        private final float top;
        private Point2D current;
        private Point2D subpathStart;

        Collector(PDPage page) {
            super(page);
            PDRectangle box = page.getCropBox();
            left = box.getLowerLeftX();
            top = box.getUpperRightY();
        }

        @Override
        public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {
            float minX = (float) Math.min(Math.min(p0.getX(), p1.getX()), Math.min(p2.getX(), p3.getX()));
            float maxX = (float) Math.max(Math.max(p0.getX(), p1.getX()), Math.max(p2.getX(), p3.getX()));
            float minY = (float) Math.min(Math.min(p0.getY(), p1.getY()), Math.min(p2.getY(), p3.getY()));
            float maxY = (float) Math.max(Math.max(p0.getY(), p1.getY()), Math.max(p2.getY(), p3.getY()));
            rects.add(new float[]{minX, minY, maxX, maxY});
            current = p0;
            subpathStart = p0;
        }

        @Override
        public void moveTo(float x, float y) {
            current = new Point2D.Float(x, y);
            subpathStart = current;
        }

        @Override
        public void lineTo(float x, float y) {
            if (current != null) {
                lines.add(new float[]{(float) current.getX(), (float) current.getY(), x, y});
            }
            current = new Point2D.Float(x, y);
        }

        @Override
        public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
            current = new Point2D.Float(x3, y3);
        }

        @Override
        public Point2D getCurrentPoint() {
            return current;
        }

        @Override
        public void closePath() {
            if (current != null && subpathStart != null) {
                lines.add(new float[]{(float) current.getX(), (float) current.getY(),
                        (float) subpathStart.getX(), (float) subpathStart.getY()});
            }
            current = subpathStart;
        }

        @Override
        public void endPath() {
            clearPath();
        }

        @Override
        public void strokePath() {
            for (float[] l : lines) {
                addLine(l[0], l[1], l[2], l[3]);
            }
            for (float[] r : rects) {
                if (r[2] - r[0] <= THIN || r[3] - r[1] <= THIN) {
                    addThin(r);
                } else {
                    addLine(r[0], r[1], r[2], r[1]);
                    addLine(r[0], r[3], r[2], r[3]);
                    addLine(r[0], r[1], r[0], r[3]);
                    addLine(r[2], r[1], r[2], r[3]);
                }
            }
            clearPath();
        }

        @Override
        public void fillPath(int windingRule) {
            for (float[] r : rects) {
                addThin(r); // shaded areas are not borders; only thin filled rectangles are
            }
            clearPath();
        }

        @Override
        public void fillAndStrokePath(int windingRule) {
            strokePath();
        }

        @Override
        public void clip(int windingRule) {
            // the clipping path is followed by "n" (endPath), which discards it
        }

        @Override
        public void drawImage(PDImage pdImage) {
        }

        @Override
        public void shadingFill(COSName shadingName) {
        }

        @Override
        protected void showType3Glyph(Matrix textRenderingMatrix, PDType3Font font, int code, Vector displacement) {
            // Type 3 glyphs are drawn with paths; they are text, not table borders
        }

        private void clearPath() {
            lines.clear();
            rects.clear();
            current = null;
            subpathStart = null;
        }

        private void addThin(float[] r) {
            float width = r[2] - r[0];
            float height = r[3] - r[1];
            if (width <= THIN && height >= MIN_SEGMENT && height > width) {
                float x = (r[0] + r[2]) / 2;
                addLine(x, r[1], x, r[3]);
            } else if (height <= THIN && width >= MIN_SEGMENT && width > height) {
                float y = (r[1] + r[3]) / 2;
                addLine(r[0], y, r[2], y);
            }
        }

        /** Coordinates in PDF user space (origin bottom-left); stored top-down, relative to the crop box. */
        private void addLine(float ax, float ay, float bx, float by) {
            float x0 = ax - left;
            float x1 = bx - left;
            float y0 = top - ay;
            float y1 = top - by;
            if (Math.abs(y0 - y1) <= 1f && Math.abs(x1 - x0) >= MIN_SEGMENT) {
                horizontals.add(new HSeg((y0 + y1) / 2, Math.min(x0, x1), Math.max(x0, x1)));
            } else if (Math.abs(x0 - x1) <= 1f && Math.abs(y1 - y0) >= MIN_SEGMENT) {
                verticals.add(new VSeg((x0 + x1) / 2, Math.min(y0, y1), Math.max(y0, y1)));
            }
        }
    }
}
