package com.daquv.quviagent.workspace;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.poi.ss.util.CellReference;

/**
 * 엑셀 수식 속의 A1 주소를 찾아 바꾼다 — 나머지 글자는 그대로 둔다. 수식을 해석하지 않으므로 처음 보는 함수나 구조적 참조가 있어도 된다.
 * 따옴표 안의 글, 대괄호 안(표의 열 이름, 다른 통합문서), 주소처럼 생긴 함수·이름은 주소가 아니다.
 */
final class SheetRefs {

    static final int MAX_ROW = 1_048_576;
    static final int MAX_COLUMN = 16_384;
    static final String LOST = "#REF!";

    private static final String WORD = "[\\p{L}\\p{N}_.?\\\\]";
    private static final String CELL = "\\$?[A-Za-z]{1,3}\\$?[0-9]{1,7}";
    private static final Pattern TOKEN = Pattern.compile(
            "\"[^\"]*+(?:\"\"[^\"]*+)*+\""
            + "|(?<sheet>'[^']*+(?:''[^']*+)*+'!|(?:\\[[^\\]]*+\\])?" + WORD + "++(?::" + WORD + "++)?!)?"
            + "(?<ref>" + CELL + ":" + CELL + "|\\$?[A-Za-z]{1,3}:\\$?[A-Za-z]{1,3}|\\$?[0-9]{1,7}:\\$?[0-9]{1,7}|" + CELL + ")"
            + "(?![\\p{L}\\p{N}_.?\\\\$(!\\[])"
            + "|'[^']*+(?:''[^']*+)*+'"
            + "|[\\p{L}\\p{N}_.?\\\\$]++");
    private static final Pattern PART = Pattern.compile("(\\$?)([A-Za-z]{0,3})(\\$?)([0-9]{0,7})");

    private SheetRefs() {}

    /** 행이나 열 하나의 자리(1부터). {@code fixed} 는 {@code $} 가 붙었다. */
    record Line(int at, boolean fixed) {}

    /** 네모난 자리. 열 전체({@code A:C})는 행이, 행 전체({@code 1:3})는 열이 null 이다. 한 칸이면 {@code single} 이고 두 끝이 같다. */
    record Area(Line column1, Line row1, Line column2, Line row2, boolean single) {

        Line first(boolean rows) {
            return rows ? row1 : column1;
        }

        Line last(boolean rows) {
            return rows ? row2 : column2;
        }

        Area with(boolean rows, Line first, Line last) {
            return rows ? new Area(column1, first, column2, last, single) : new Area(first, row1, last, row2, single);
        }

        String text() {
            String from = text(column1, row1);
            return single ? from : from + ":" + text(column2, row2);
        }

        private static String text(Line column, Line row) {
            return (column == null ? "" : (column.fixed() ? "$" : "") + CellReference.convertNumToColString(column.at() - 1))
                    + (row == null ? "" : (row.fixed() ? "$" : "") + row.at());
        }
    }

    interface Edit {
        /**
         * @param sheet 주소에 적힌 시트 이름, 안 적혔으면 null. 다른 통합문서나 여러 시트에 걸친 주소({@code Sheet1:Sheet3!A1})는
         *              {@code [} 나 {@code :} 가 든 채로 온다 — 시트 이름에는 쓸 수 없는 글자다
         * @return 바꾼 자리, 그대로면 받은 것, 갈 곳이 없으면 null
         */
        Area apply(String sheet, Area area);
    }

    static String rewrite(String formula, Edit edit) {
        Matcher m = TOKEN.matcher(formula);
        StringBuilder out = null;
        int done = 0;
        int at = 0;
        while (at < formula.length()) {
            // 표의 열 이름과 다른 통합문서의 이름은 대괄호 안이다 — 안에 무엇이 있든 주소가 아니다.
            if (formula.charAt(at) == '[' && !externalSheet(m, formula, at)) {
                at = pastBrackets(formula, at);
                continue;
            }
            m.region(at, formula.length()).useTransparentBounds(true);
            if (!m.lookingAt()) {
                at++;
                continue;
            }
            Area area = m.group("ref") == null ? null : areaOf(m.group("ref"));
            if (area != null) {
                Area moved = edit.apply(sheetOf(m.group("sheet")), area);
                if (!area.equals(moved)) {
                    if (out == null) out = new StringBuilder(formula.length() + 16);
                    out.append(formula, done, m.start("ref")).append(moved == null ? LOST : moved.text());
                    done = m.end();
                }
            }
            at = m.end();
        }
        return out == null ? formula : out.append(formula, done, formula.length()).toString();
    }

    private static boolean externalSheet(Matcher m, String formula, int at) {
        return m.region(at, formula.length()).useTransparentBounds(true).lookingAt() && m.group("sheet") != null;
    }

    private static int pastBrackets(String formula, int from) {
        int depth = 0;
        for (int i = from; i < formula.length(); i++) {
            char c = formula.charAt(i);
            if (c == '\'') i++;          // 열 이름 속의 대괄호 앞에 붙는다
            else if (c == '[') depth++;
            else if (c == ']' && --depth == 0) return i + 1;
        }
        return formula.length();
    }

    private static String sheetOf(String prefix) {
        if (prefix == null) return null;
        String name = prefix.substring(0, prefix.length() - 1);
        return name.startsWith("'") ? name.substring(1, name.length() - 1).replace("''", "'") : name;
    }

    /** @return 주소가 아니거나 시트의 범위를 벗어나면 null */
    static Area areaOf(String ref) {
        int colon = ref.indexOf(':');
        Line[] from = part(colon < 0 ? ref : ref.substring(0, colon));
        Line[] to = colon < 0 ? from : part(ref.substring(colon + 1));
        if (from == null || to == null || (from[0] == null) != (to[0] == null) || (from[1] == null) != (to[1] == null)
                || colon < 0 && (from[0] == null || from[1] == null)) {
            return null;
        }
        return new Area(from[0], from[1], to[0], to[1], colon < 0);
    }

    private static Line[] part(String text) {
        Matcher m = PART.matcher(text);
        if (!m.matches()) return null;
        String letters = m.group(2);
        String digits = m.group(4);
        // `$1` 의 $ 는 첫 묶음에 잡힌다.
        boolean rowFixed = !m.group(3).isEmpty() || letters.isEmpty() && !m.group(1).isEmpty();
        Line column = letters.isEmpty() ? null
                : new Line(CellReference.convertColStringToIndex(letters.toUpperCase(Locale.ROOT)) + 1, !m.group(1).isEmpty());
        Line row = digits.isEmpty() ? null : new Line(Integer.parseInt(digits), rowFixed);
        if (column == null && row == null || column != null && column.at() > MAX_COLUMN
                || row != null && (row.at() < 1 || row.at() > MAX_ROW)) {
            return null;
        }
        return new Line[] {column, row};
    }

    /**
     * {@code at} 앞에 {@code count} 줄을 넣은 뒤의 자리.
     *
     * @param grow 넣는 자리 바로 앞에서 끝나는 여러 줄짜리 범위가 새 줄까지 품는다
     */
    static Area shift(Area area, boolean rows, int at, int count, boolean grow) {
        Line first = area.first(rows);
        Line last = area.last(rows);
        if (first == null) return area;
        int max = rows ? MAX_ROW : MAX_COLUMN;
        boolean grown = grow && endsBefore(area, rows, at);
        if (last.at() < at && first.at() < at && !grown) return area;
        return area.with(rows, moved(first, at, count, max), grown ? new Line(last.at() + count, last.fixed()) : moved(last, at, count, max));
    }

    private static Line moved(Line line, int at, int count, int max) {
        return line.at() < at ? line : new Line(Math.min(line.at() + count, max), line.fixed());
    }

    /** {@code at} 바로 앞에서 끝나는, 그 방향으로 두 줄 이상인 범위인가. */
    static boolean endsBefore(Area area, boolean rows, int at) {
        Line first = area.first(rows);
        Line last = area.last(rows);
        return first != null && last.at() == at - 1 && first.at() < last.at();
    }

    /** 수식을 다른 칸에 옮겨 적은 것 — {@code $} 가 없는 자리만 따라 움직인다. */
    static String translate(String formula, int rows, int columns) {
        if (rows == 0 && columns == 0) return formula;
        return rewrite(formula, (sheet, a) -> {
            Line c1 = slid(a.column1(), columns, MAX_COLUMN);
            Line c2 = slid(a.column2(), columns, MAX_COLUMN);
            Line r1 = slid(a.row1(), rows, MAX_ROW);
            Line r2 = slid(a.row2(), rows, MAX_ROW);
            boolean lost = a.column1() != null && (c1 == null || c2 == null) || a.row1() != null && (r1 == null || r2 == null);
            return lost ? null : new Area(c1, r1, c2, r2, a.single());
        });
    }

    private static Line slid(Line line, int by, int max) {
        if (line == null || line.fixed()) return line;
        int at = line.at() + by;
        return at < 1 || at > max ? null : new Line(at, false);
    }
}
