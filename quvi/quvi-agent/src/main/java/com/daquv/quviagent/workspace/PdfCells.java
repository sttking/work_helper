package com.daquv.quviagent.workspace;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import com.daquv.quviagent.workspace.fileextract.PdfTextExtractor;

/**
 * 한 쪽에 선으로 그려진 표의 칸들. pdf 에는 표가 없고 선과 글자만 있어, 선이 둘러싼 네모를 칸으로 읽는다.
 *
 * <p>한글·워드가 낸 표는 맨 왼쪽과 오른쪽의 세로선이 없는 일이 많다 — 같은 자리에서 시작하거나 끝나는 가로선 사이는 막힌 것으로 본다. 선은
 * 획으로도, 얇게 칠한 네모로도 온다.
 */
final class PdfCells {

    /** 선 하나의 두께와, 같은 자리로 볼 어긋남(pt). */
    private static final float NEAR = 1.5f;
    private static final float THIN = 3f;
    /** 겹줄 테두리의 두 줄 사이처럼, 글이 들어갈 수 없는 칸. */
    private static final float NARROW = 5f;
    private static final float IMPLIED_WALL = 250f;
    private static final int MAX_LINES = 20_000;
    private static final int MAX_GRID = 250_000;

    /** 글자 하나. 자리는 쪽의 좌표로 잰 한가운데다. */
    record Glyph(String text, float x, float y, float size) {}

    /** 칸 하나. {@code text} 는 읽는 순서로 이은 글, {@code size} 는 그 글의 크기(빈 칸은 0). */
    record Box(float left, float bottom, float right, float top, String text, float size) {
        float width() {
            return right - left;
        }

        float height() {
            return top - bottom;
        }

        private boolean holds(float x, float y) {
            return x > left && x < right && y > bottom && y < top;
        }
    }

    /** {@code at} 자리에서 {@code from} 부터 {@code to} 까지 난 선. */
    private record Line(float at, float from, float to) {}

    private final List<Box> boxes;

    private PdfCells(List<Box> boxes) {
        this.boxes = boxes;
    }

    /** 위에서 아래로, 왼쪽에서 오른쪽으로. */
    List<Box> boxes() {
        return boxes;
    }

    /** {@code from} 에서 옮긴 칸 — 여러 칸에 걸친 칸에서는 맨 위, 맨 왼쪽의 것으로 간다. 표를 벗어나면 null. */
    Box moved(Box from, int right, int down) {
        Box at = from;
        for (int i = 0; i < Math.abs(down) && at != null; i++) at = next(at, 0, down > 0 ? -1 : 1);
        for (int i = 0; i < Math.abs(right) && at != null; i++) at = next(at, right > 0 ? 1 : -1, 0);
        return at;
    }

    private Box next(Box from, int dx, int dy) {
        float x = dx > 0 ? from.right() + NEAR : dx < 0 ? from.left() - NEAR : from.left() + NARROW;
        float y = dy > 0 ? from.top() + NEAR : dy < 0 ? from.bottom() - NEAR : from.top() - NARROW;
        // 겹줄 사이의 틈은 건너뛴다.
        for (int step = 0; step < 2 * NARROW; step++) {
            for (Box b : boxes) if (b != from && b.holds(x, y)) return b;
            x += dx;
            y += dy;
        }
        return null;
    }

    static PdfCells of(PDPage page, List<Glyph> glyphs) throws IOException {
        Lines lines = new Lines(page);
        lines.processPage(page);
        List<Line> across = joined(lines.across);
        List<Line> down = new ArrayList<>(lines.down);
        implied(across, down);
        down = joined(down);
        float[] xs = places(down);
        float[] ys = places(across);
        int columns = xs.length - 1;
        int rows = ys.length - 1;
        if (columns < 1 || rows < 1 || (long) columns * rows > MAX_GRID) return new PdfCells(List.of());

        boolean[][] wallLeft = new boolean[columns + 1][rows];
        for (Line l : down) {
            int x = placeOf(xs, l.at());
            for (int r = 0; r < rows; r++) wallLeft[x][r] |= covers(l, ys[r], ys[r + 1]);
        }
        boolean[][] wallBelow = new boolean[columns][rows + 1];
        for (Line l : across) {
            int y = placeOf(ys, l.at());
            for (int c = 0; c < columns; c++) wallBelow[c][y] |= covers(l, xs[c], xs[c + 1]);
        }
        List<Box> found = new ArrayList<>();
        boolean[][] seen = new boolean[columns][rows];
        for (int r = rows - 1; r >= 0; r--) {
            for (int c = 0; c < columns; c++) {
                if (seen[c][r]) continue;
                Box box = flood(c, r, xs, ys, wallLeft, wallBelow, seen);
                if (box != null && box.width() >= NARROW && box.height() >= NARROW) found.add(withText(box, glyphs));
            }
        }
        found.sort(Comparator.comparing((Box b) -> -b.top()).thenComparing(Box::left));
        return new PdfCells(List.copyOf(found));
    }

    /** 벽을 만날 때까지 넓힌 자리. 네모가 아니거나 바깥으로 트였으면 null. */
    private static Box flood(int column, int row, float[] xs, float[] ys, boolean[][] wallLeft, boolean[][] wallBelow, boolean[][] seen) {
        int columns = xs.length - 1;
        int rows = ys.length - 1;
        List<int[]> open = new ArrayList<>(List.of(new int[] {column, row}));
        seen[column][row] = true;
        int minC = column, maxC = column, minR = row, maxR = row, count = 0;
        boolean outside = false;
        while (!open.isEmpty()) {
            int[] at = open.remove(open.size() - 1);
            int c = at[0], r = at[1];
            count++;
            minC = Math.min(minC, c);
            maxC = Math.max(maxC, c);
            minR = Math.min(minR, r);
            maxR = Math.max(maxR, r);
            int[][] ways = {{c - 1, r, wallLeft[c][r] ? 1 : 0}, {c + 1, r, wallLeft[c + 1][r] ? 1 : 0},
                    {c, r - 1, wallBelow[c][r] ? 1 : 0}, {c, r + 1, wallBelow[c][r + 1] ? 1 : 0}};
            for (int[] way : ways) {
                if (way[2] == 1) continue;
                if (way[0] < 0 || way[0] >= columns || way[1] < 0 || way[1] >= rows) {
                    outside = true;
                } else if (!seen[way[0]][way[1]]) {
                    seen[way[0]][way[1]] = true;
                    open.add(way);
                }
            }
        }
        return outside || count != (maxC - minC + 1) * (maxR - minR + 1) ? null
                : new Box(xs[minC], ys[minR], xs[maxC + 1], ys[maxR + 1], "", 0);
    }

    private static Box withText(Box box, List<Glyph> glyphs) {
        StringBuilder text = new StringBuilder();
        float size = 0;
        for (Glyph g : glyphs) {
            if (!box.holds(g.x(), g.y())) continue;
            text.append(g.text());
            if (!g.text().isBlank()) size = Math.max(size, g.size());
        }
        return new Box(box.left(), box.bottom(), box.right(), box.top(), text.toString().strip(), size);
    }

    private static boolean covers(Line line, float from, float to) {
        return line.from() <= from + NEAR && line.to() >= to - NEAR;
    }

    // 같은 왼쪽 끝(오른쪽 끝)을 가진 이웃한 가로선 사이는 막혔다.
    private static void implied(List<Line> across, List<Line> down) {
        List<Line> byHeight = across.stream().sorted(Comparator.comparing(Line::at)).toList();
        for (int i = 0; i < byHeight.size(); i++) {
            Line low = byHeight.get(i);
            boolean left = false, right = false;
            for (int j = i + 1; j < byHeight.size() && !(left && right); j++) {
                Line high = byHeight.get(j);
                if (high.at() - low.at() > IMPLIED_WALL) break;
                if (high.at() - low.at() <= NEAR) continue;
                if (!left && Math.abs(high.from() - low.from()) <= NEAR) {
                    down.add(new Line(low.from(), low.at(), high.at()));
                    left = true;
                }
                if (!right && Math.abs(high.to() - low.to()) <= NEAR) {
                    down.add(new Line(low.to(), low.at(), high.at()));
                    right = true;
                }
            }
        }
    }

    /** 한 줄로 이어지는 토막들을 하나로 — 칸마다 따로 그은 선이 흔하다. */
    private static List<Line> joined(List<Line> lines) {
        List<Line> sorted = lines.stream().sorted(Comparator.comparing(Line::at)).toList();
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < sorted.size();) {
            int end = i + 1;
            while (end < sorted.size() && sorted.get(end).at() - sorted.get(i).at() <= NEAR) end++;
            float at = sorted.get(i).at();
            Line now = null;
            for (Line l : sorted.subList(i, end).stream().sorted(Comparator.comparing(Line::from)).toList()) {
                if (now != null && l.from() <= now.to() + NEAR) {
                    now = new Line(at, now.from(), Math.max(now.to(), l.to()));
                } else {
                    if (now != null) out.add(now);
                    now = new Line(at, l.from(), l.to());
                }
            }
            out.add(now);
            i = end;
        }
        out.removeIf(l -> l.to() - l.from() < NARROW);
        return out;
    }

    private static float[] places(List<Line> lines) {
        List<Float> out = new ArrayList<>();
        lines.stream().map(Line::at).sorted().forEach(at -> {
            if (out.isEmpty() || at - out.get(out.size() - 1) > NEAR) out.add(at);
        });
        float[] places = new float[out.size()];
        for (int i = 0; i < places.length; i++) places[i] = out.get(i);
        return places;
    }

    private static int placeOf(float[] places, float at) {
        int best = 0;
        for (int i = 1; i < places.length; i++) if (Math.abs(places[i] - at) < Math.abs(places[best] - at)) best = i;
        return best;
    }

    /**
     * 한 쪽의 글자들, 줄의 순서로.
     *
     * @throws IllegalArgumentException 글을 뽑을 때의 상한보다 글자가 많은 쪽
     */
    static List<Glyph> glyphs(PDDocument document, int page) throws IOException {
        PDRectangle crop = document.getPage(page).getCropBox();
        List<Glyph> out = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper() {
            @Override
            protected void processTextPosition(TextPosition t) {
                if (t.getUnicode() == null || t.getUnicode().isEmpty()) return;
                if (out.size() >= PdfTextExtractor.MAX_PAGE_CHARS) {
                    throw new IllegalArgumentException("Page " + (page + 1) + " of the pdf carries over " + PdfTextExtractor.MAX_PAGE_CHARS
                            + " characters — far past a real page; not read");
                }
                float size = t.getYScale();
                out.add(new Glyph(t.getUnicode(), crop.getLowerLeftX() + t.getTextMatrix().getTranslateX() + t.getWidth() / 2,
                        crop.getLowerLeftY() + t.getTextMatrix().getTranslateY() + size * 0.35f, size));
            }
        };
        stripper.setStartPage(page + 1);
        stripper.setEndPage(page + 1);
        stripper.writeText(document, new OutputStreamWriter(OutputStream.nullOutputStream(), StandardCharsets.UTF_8));
        // 같은 줄로 볼 만큼만 뭉뚱그린다 — 한 줄 안에서 글자마다 밑선이 조금씩 다르다.
        out.sort(Comparator.comparing((Glyph g) -> -Math.round(g.y() / 4f)).thenComparing(Glyph::x));
        return out;
    }

    /** 쪽의 가로선과 세로선. */
    private static final class Lines extends PDFGraphicsStreamEngine {

        private final List<Line> across = new ArrayList<>();
        private final List<Line> down = new ArrayList<>();
        /** 지금 경로의 이어진 토막들. */
        private final List<List<float[]>> path = new ArrayList<>();

        Lines(PDPage page) {
            super(page);
        }

        private void line(float[] a, float[] b) {
            if (across.size() + down.size() > MAX_LINES) return;
            if (Math.abs(a[1] - b[1]) <= NEAR && Math.abs(a[0] - b[0]) > NEAR) {
                across.add(new Line((a[1] + b[1]) / 2, Math.min(a[0], b[0]), Math.max(a[0], b[0])));
            } else if (Math.abs(a[0] - b[0]) <= NEAR && Math.abs(a[1] - b[1]) > NEAR) {
                down.add(new Line((a[0] + b[0]) / 2, Math.min(a[1], b[1]), Math.max(a[1], b[1])));
            }
        }

        private void stroked() {
            for (List<float[]> part : path) {
                for (int i = 1; i < part.size(); i++) {
                    if (part.get(i).length == 2) line(part.get(i - 1), part.get(i));
                }
            }
        }

        private void filled() {
            for (List<float[]> part : path) {
                float left = Float.MAX_VALUE, bottom = Float.MAX_VALUE, right = -Float.MAX_VALUE, top = -Float.MAX_VALUE;
                for (float[] p : part) {
                    left = Math.min(left, p[0]);
                    right = Math.max(right, p[0]);
                    bottom = Math.min(bottom, p[1]);
                    top = Math.max(top, p[1]);
                }
                float middleX = (left + right) / 2, middleY = (bottom + top) / 2;
                if (top - bottom <= THIN && right - left > THIN) line(new float[] {left, middleY}, new float[] {right, middleY});
                else if (right - left <= THIN && top - bottom > THIN) line(new float[] {middleX, bottom}, new float[] {middleX, top});
            }
        }

        private void add(float... point) {
            if (path.isEmpty()) path.add(new ArrayList<>());
            path.get(path.size() - 1).add(point);
        }

        @Override
        public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {
            path.add(new ArrayList<>());
            for (Point2D p : new Point2D[] {p0, p1, p2, p3, p0}) add((float) p.getX(), (float) p.getY());
        }

        @Override
        public void moveTo(float x, float y) {
            path.add(new ArrayList<>());
            add(x, y);
        }

        @Override
        public void lineTo(float x, float y) {
            add(x, y);
        }

        // 굽은 선의 끝은 셋째 값을 달아 곧은 토막으로 세지 않는다.
        @Override
        public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
            add(x3, y3, 1);
        }

        @Override
        public Point2D getCurrentPoint() {
            if (path.isEmpty()) return new Point2D.Float();
            List<float[]> part = path.get(path.size() - 1);
            float[] last = part.get(part.size() - 1);
            return new Point2D.Float(last[0], last[1]);
        }

        @Override
        public void closePath() {
            if (path.isEmpty()) return;
            float[] first = path.get(path.size() - 1).get(0);
            add(first[0], first[1]);
        }

        @Override
        public void endPath() {
            path.clear();
        }

        @Override
        public void strokePath() {
            stroked();
            path.clear();
        }

        @Override
        public void fillPath(int rule) {
            filled();
            path.clear();
        }

        @Override
        public void fillAndStrokePath(int rule) {
            stroked();
            path.clear();
        }

        @Override
        public void clip(int rule) {}

        @Override
        public void shadingFill(COSName name) {}

        @Override
        public void drawImage(PDImage image) {}
    }
}
