package com.daquv.quvi.service.document;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.daquv.quvi.service.document.DocumentIndexService.DocumentReadRefusal;

import lombok.RequiredArgsConstructor;

/**
 * agent SQL 안의 {@code DOCUMENT_SEARCH} · {@code DOCUMENT_READ} 호출.
 *
 * <p>두 함수는 DuckDB 의 함수가 아니다. 실행 전에 이 클래스가 호출을 결과 행을 담은 부분 질의로 바꿔 끼우고, 그렇게 풀린 문장이
 * {@link DocumentSqlRunner} 에서 돈다. 그래서 인자는 <b>리터럴</b>이어야 한다 — 값이 SQL 안에서 계산되면 실행 전에 알 수 없다.
 */
@Component
@RequiredArgsConstructor
public class DocumentFunctions {

    public static final String SEARCH = "DOCUMENT_SEARCH";
    public static final String READ = "DOCUMENT_READ";

    private static final Pattern ANY_CALL = Pattern.compile("\\bDOCUMENT_(SEARCH|READ)\\s*\\(",
            Pattern.CASE_INSENSITIVE);
    private static final int MAX_CALLS_PER_STATEMENT = 3;

    private final DocumentIndexService index;

    /** 이 문장이 문서 함수를 부르는가 — 부르면 고객 DB 가 아니라 여기서 풀려 돈다. */
    public static boolean mentions(String sql) {
        return sql != null && calls(sql).find();
    }

    /**
     * 문서 함수 호출을 각각 결과 행을 담은 부분 질의로 바꾼다. 호출이 없으면 그대로 돌려준다.
     *
     * @param versionId 이 질문이 도는 version — 그 version 의 항목(쓴 이름·설명)으로 찾고 읽는다. null 이면 active main
     * @param maxChars 한 문장의 읽기들이 나눠 쓰는 글자 수 상한 (읽기 예산)
     * @throws DocumentReadRefusal 인자가 리터럴이 아니거나 문서를 읽을 수 없을 때
     */
    public String expand(Long universeId, Long versionId, String sql, int maxChars) {
        // 한 문장의 읽기들이 예산 하나를 나눠 쓴다 — 읽기마다 예산을 다 주면 둘만 읽어도 문장 결과가 예산을 넘어 통째로 거부된다.
        // 예산은 거부가 아니라 자르기다(DOC-C3): 나눠 자른 각 읽기는 next_offset 으로 이어 읽는다.
        int perRead = Math.max(1, maxChars / Math.max(1, countReads(sql)));
        Matcher matcher = calls(sql);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        int searches = 0;
        int reads = 0;
        while (matcher.find(cursor)) {
            boolean read = READ.equalsIgnoreCase("DOCUMENT_" + matcher.group(1));
            if (read ? ++reads > MAX_CALLS_PER_STATEMENT : ++searches > MAX_CALLS_PER_STATEMENT) {
                throw tooManyCalls(read);
            }
            out.append(sql, cursor, matcher.start());
            try {
                if (read) {
                    ReadCall call = parseRead(sql, matcher.end());
                    out.append(asSubquery(
                            index.read(universeId, versionId, call.name(), call.offset(), call.length(), perRead)));
                    cursor = call.end();
                } else {
                    SearchCall call = parseSearch(sql, matcher.end());
                    out.append(asTable(index.find(universeId, versionId, call.query(), call.k())));
                    cursor = call.end();
                }
            } catch (BadArguments bad) {
                throw read ? readUsage() : searchUsage();
            }
        }
        return cursor == 0 ? sql : out.append(sql, cursor, sql.length()).toString();
    }

    private static int countReads(String sql) {
        Matcher matcher = calls(sql);
        int reads = 0;
        while (matcher.find()) {
            if (READ.equalsIgnoreCase("DOCUMENT_" + matcher.group(1))) {
                reads++;
            }
        }
        return reads;
    }

    /**
     * 색인을 건드리지 않고 호출 형식만 본다 — 호출 수와 리터럴 인자. {@link #expand} 가 같은 까닭으로 거절할 문장을 같은 메시지로
     * 거절한다. 문서가 있는지, 이름이 맞는지는 보지 않는다.
     *
     * @throws DocumentReadRefusal 형식이 어긋날 때
     */
    public static void checkForm(String sql) {
        Matcher matcher = calls(sql);
        int cursor = 0;
        int searches = 0;
        int reads = 0;
        while (matcher.find(cursor)) {
            boolean read = READ.equalsIgnoreCase("DOCUMENT_" + matcher.group(1));
            if (read ? ++reads > MAX_CALLS_PER_STATEMENT : ++searches > MAX_CALLS_PER_STATEMENT) {
                throw tooManyCalls(read);
            }
            try {
                cursor = read ? parseRead(sql, matcher.end()).end() : parseSearch(sql, matcher.end()).end();
            } catch (BadArguments bad) {
                throw read ? readUsage() : searchUsage();
            }
        }
    }

    /**
     * 문자열 리터럴·따옴표 식별자·주석 밖의 호출만 찾는 matcher. 위치는 원문과 같으므로 인자는 원문에서 읽는다.
     */
    private static Matcher calls(String sql) {
        return ANY_CALL.matcher(maskQuotedAndComments(sql));
    }

    // 정규식으로 원문을 훑으면 LIKE '%DOCUMENT_READ(%' 나 주석 안의 이름도 호출로 읽어, 고객 DB 로 갈 문장을 사용법 오류로 거절한다.
    // 그 구간을 같은 길이의 공백으로 덮어 위치를 원문과 맞춘다.
    private static String maskQuotedAndComments(String sql) {
        char[] masked = sql.toCharArray();
        int i = 0;
        while (i < masked.length) {
            int end;
            char c = sql.charAt(i);
            if (c == '\'' || c == '"') {
                end = quotedEnd(sql, i, c);
            } else if (sql.startsWith("--", i)) {
                int newline = sql.indexOf('\n', i);
                end = newline < 0 ? sql.length() : newline;
            } else if (sql.startsWith("/*", i)) {
                int close = sql.indexOf("*/", i + 2);
                end = close < 0 ? sql.length() : close + 2;
            } else {
                i++;
                continue;
            }
            Arrays.fill(masked, i, end, ' ');
            i = end;
        }
        return new String(masked);
    }

    /** {@code from} 의 여는 따옴표에 짝이 되는 닫는 따옴표 바로 뒤. 두 번 겹친 따옴표는 글자다. 닫히지 않으면 끝까지. */
    private static int quotedEnd(String sql, int from, char quote) {
        int i = from + 1;
        while (i < sql.length()) {
            if (sql.charAt(i) == quote) {
                if (peek(sql, i + 1) != quote) {
                    return i + 1;
                }
                i++;
            }
            i++;
        }
        return sql.length();
    }

    private record ReadCall(String name, int offset, Integer length, int end) {}

    private record SearchCall(String query, Integer k, int end) {}

    /** {@code DOCUMENT_SEARCH(} 바로 뒤에서 {@code 'query' [, [k :=] n] )} 를 읽는다. */
    private static SearchCall parseSearch(String sql, int from) {
        int[] pos = {skipSpace(sql, from)};
        String query = readString(sql, pos);
        Integer k = null;
        pos[0] = skipSpace(sql, pos[0]);
        if (peek(sql, pos[0]) == ',') {
            pos[0] = skipSpace(sql, pos[0] + 1);
            pos[0] = skipSpace(sql, skipNamedK(sql, pos[0]));
            k = readInt(sql, pos);
            pos[0] = skipSpace(sql, pos[0]);
        }
        if (peek(sql, pos[0]) != ')') {
            throw new BadArguments();
        }
        return new SearchCall(query, k, pos[0] + 1);
    }

    /** 이름 인자 표기 {@code k :=} 를 건너뛴다 — DuckDB 매크로 문법에서 건너온 호출도 받는다. */
    private static int skipNamedK(String sql, int at) {
        if (!sql.regionMatches(true, at, "k", 0, 1)) {
            return at;
        }
        int i = skipSpace(sql, at + 1);
        return sql.startsWith(":=", i) ? i + 2 : at;
    }

    /** {@code DOCUMENT_READ(} 바로 뒤에서 {@code 'name' [, offset [, length]] )} 를 읽는다. */
    private static ReadCall parseRead(String sql, int from) {
        int[] pos = {skipSpace(sql, from)};
        String name = readString(sql, pos);
        int offset = 0;
        Integer length = null;
        pos[0] = skipSpace(sql, pos[0]);
        if (peek(sql, pos[0]) == ',') {
            pos[0] = skipSpace(sql, pos[0] + 1);
            offset = readInt(sql, pos);
            pos[0] = skipSpace(sql, pos[0]);
            if (peek(sql, pos[0]) == ',') {
                pos[0] = skipSpace(sql, pos[0] + 1);
                length = readInt(sql, pos);
                pos[0] = skipSpace(sql, pos[0]);
            }
        }
        if (peek(sql, pos[0]) != ')') {
            throw new BadArguments();
        }
        return new ReadCall(name, offset, length, pos[0] + 1);
    }

    private static String readString(String sql, int[] pos) {
        if (peek(sql, pos[0]) != '\'') {
            throw new BadArguments();
        }
        StringBuilder value = new StringBuilder();
        int i = pos[0] + 1;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '\'') {
                if (peek(sql, i + 1) == '\'') {
                    value.append('\'');
                    i += 2;
                    continue;
                }
                pos[0] = i + 1;
                return value.toString();
            }
            value.append(c);
            i++;
        }
        throw new BadArguments();
    }

    private static int readInt(String sql, int[] pos) {
        int i = pos[0];
        while (i < sql.length() && Character.isDigit(sql.charAt(i))) {
            i++;
        }
        if (i == pos[0]) {
            throw new BadArguments();
        }
        try {
            int value = Integer.parseInt(sql.substring(pos[0], i));
            pos[0] = i;
            return value;
        } catch (NumberFormatException tooBig) {
            throw new BadArguments();
        }
    }

    private static int skipSpace(String sql, int from) {
        int i = from;
        while (i < sql.length() && Character.isWhitespace(sql.charAt(i))) {
            i++;
        }
        return i;
    }

    private static char peek(String sql, int i) {
        return i < sql.length() ? sql.charAt(i) : '\0';
    }

    /** 인자를 리터럴로 읽지 못했다 — 어느 함수의 사용법을 돌려줄지는 호출한 쪽이 안다. */
    private static final class BadArguments extends RuntimeException {
        BadArguments() {
            super(null, null, false, false);
        }
    }

    private static DocumentReadRefusal tooManyCalls(boolean read) {
        return new DocumentReadRefusal("한 문장에서 " + (read ? READ : SEARCH) + " 는 " + MAX_CALLS_PER_STATEMENT
                + "번까지 부를 수 있습니다." + (read ? " Document 를 나눠 읽으세요." : ""));
    }

    private static DocumentReadRefusal readUsage() {
        return new DocumentReadRefusal("DOCUMENT_READ 는 DOCUMENT_READ('Document 이름' [, 시작 위치 [, 글자 수]]) 형태이고 "
                + "인자는 값 그대로(리터럴)여야 합니다. 이름은 DOCUMENT_SEARCH 가 돌려준 name 입니다.");
    }

    private static DocumentReadRefusal searchUsage() {
        return new DocumentReadRefusal("DOCUMENT_SEARCH 는 DOCUMENT_SEARCH('질의' [, 후보 수]) 형태이고 "
                + "인자는 값 그대로(리터럴)여야 합니다.");
    }

    private static String literal(String value) {
        return "'" + value.replace("\u0000", "").replace("'", "''") + "'";
    }

    /** text · offset · length · total_chars · next_offset 을 담은 한 행. next_offset 이 NULL 이면 끝이다. */
    private static String asSubquery(DocumentIndexService.Slice slice) {
        String next = slice.nextOffset() == null ? "CAST(NULL AS BIGINT)" : String.valueOf(slice.nextOffset());
        return "(SELECT " + literal(slice.text()) + " AS text, " + slice.offset() + " AS \"offset\", " + slice.length()
                + " AS length, " + slice.totalChars() + " AS total_chars, " + next + " AS next_offset)";
    }

    /** name · description · score 를 담은 표. 찾은 것이 없으면 행이 없는 같은 모양의 표다. */
    private static String asTable(List<DocumentSearch.Hit> hits) {
        if (hits.isEmpty()) {
            return "(SELECT CAST(NULL AS VARCHAR) AS name, CAST(NULL AS VARCHAR) AS description,"
                    + " CAST(NULL AS DOUBLE) AS score WHERE 1 = 0)";
        }
        StringBuilder rows = new StringBuilder();
        for (DocumentSearch.Hit hit : hits) {
            String description = hit.description() == null ? "CAST(NULL AS VARCHAR)" : literal(hit.description());
            rows.append(rows.length() == 0 ? "" : ", ")
                    .append('(').append(literal(hit.name())).append(", ").append(description).append(", CAST(")
                    .append(hit.score()).append(" AS DOUBLE))");
        }
        return "(SELECT name, description, score FROM (VALUES " + rows + ") AS document_search(name, description, score))";
    }
}
