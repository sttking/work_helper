package com.daquv.quvi.service.sl.io;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * CREATE TABLE DDL 에서 Physical Table 의 이름·컬럼·type·comment 만 읽는다. 방언을 해석하지 않는다 — 제약·storage·옵션
 * 절은 건너뛰고, 본문을 가진 정의(view, {@code CREATE TABLE … AS SELECT})는 거절로 돌려준다.
 * 이름은 적힌 철자 그대로 둔다(따옴표는 벗긴다). 대조는 호출자가 대소문자를 접어서 한다.
 * 한 테이블을 두 번 정의했는지는 보지 않는다 — 놓일 자리는 요청과 소스의 기본값까지 알아야 정해진다.
 */
final class CreateTableDdl {

    record Column(String name, String type, String comment) {
    }

    /** database·schema 는 DDL 이 이름을 한정했을 때만 채운다 — 두 마디는 schema.table, 세 마디는 database.schema.table. */
    record Table(int statement, String database, String schema, String name, String comment, List<Column> columns) {
    }

    /** {@code statement} 는 1 부터 센 문장 번호 — 운영자가 붙여 넣은 글에서 그 자리를 찾는 핸들이다. */
    record Refusal(int statement, String reason) {
    }

    record Result(List<Table> tables, List<Refusal> refusals, int ignoredStatements) {
    }

    private enum Kind { WORD, QUOTED, STRING, PUNCT, END }

    private record Token(Kind kind, String text) {
        boolean is(String word) {
            return kind == Kind.WORD && text.equalsIgnoreCase(word);
        }

        boolean punct(char c) {
            return kind == Kind.PUNCT && text.length() == 1 && text.charAt(0) == c;
        }

        boolean name() {
            return kind == Kind.WORD || kind == Kind.QUOTED;
        }
    }

    private static final Set<String> TABLE_ELEMENT_NOT_COLUMN = Set.of(
            "CONSTRAINT", "PRIMARY", "UNIQUE", "FOREIGN", "CHECK", "INDEX", "KEY", "FULLTEXT", "SPATIAL",
            "EXCLUDE", "PERIOD", "LIKE", "SUPPLEMENTAL");

    // type 뒤에 오는 컬럼 절의 첫 낱말 — 여기서 type 이 끝난다. WITH 는 "WITH TIME ZONE" 이면 type 의 일부라 따로 본다.
    private static final Set<String> COLUMN_CLAUSE = Set.of(
            "NOT", "NULL", "DEFAULT", "PRIMARY", "UNIQUE", "REFERENCES", "CHECK", "CONSTRAINT", "COLLATE",
            "GENERATED", "AUTO_INCREMENT", "AUTOINCREMENT", "IDENTITY", "COMMENT", "ENCODE", "CHARACTER", "CHARSET",
            "ON", "AS", "ENABLE", "DISABLE", "SPARSE", "VISIBLE", "INVISIBLE", "ROWGUIDCOL", "FILESTREAM", "MASKED",
            "ENCRYPTED", "KEY", "COMPRESS", "STORAGE", "SRID");

    private CreateTableDdl() {
    }

    static Result parse(String ddl) {
        List<List<Token>> statements = split(tokenize(ddl == null ? "" : ddl));
        List<Table> tables = new ArrayList<>();
        List<Refusal> refusals = new ArrayList<>();
        Map<String, String> tableComments = new HashMap<>();
        Map<String, String> columnComments = new HashMap<>();
        int ignored = 0;
        for (int i = 0; i < statements.size(); i++) {
            List<Token> t = statements.get(i);
            int number = i + 1;
            if (t.get(0).is("CREATE")) {
                int head = createdKind(t);
                if (head < 0) {
                    ignored++;
                } else if (t.get(head).is("VIEW")) {
                    refusals.add(new Refusal(number, "view 는 본문 SQL 을 가진 정의라 받지 않는다 — CREATE TABLE 만 받는다"));
                } else {
                    Object parsed = table(t, head + 1, number);
                    if (parsed instanceof Refusal refusal) {
                        refusals.add(refusal);
                    } else {
                        tables.add((Table) parsed);
                    }
                }
            } else if (t.get(0).is("COMMENT") && t.size() > 2 && t.get(1).is("ON")) {
                if (!readCommentOn(t, tableComments, columnComments)) ignored++;
            } else {
                ignored++;
            }
        }
        List<Table> withComments = tables.stream()
                .map(table -> attachComments(table, tableComments, columnComments))
                .toList();
        return new Result(withComments, refusals, ignored);
    }

    /** @return 만드는 것을 가리키는 낱말(TABLE·VIEW)의 위치, 둘 다 아니면 -1 */
    private static int createdKind(List<Token> t) {
        // 수식어(OR REPLACE, GLOBAL TEMPORARY, MATERIALIZED, ALGORITHM=…, DEFINER=… 등)는 방언마다 달라 목록으로 넘기지 않고,
        // 첫 괄호 전까지 TABLE·VIEW 낱말을 찾는다.
        for (int i = 1; i < t.size() && i < 16; i++) {
            Token token = t.get(i);
            if (token.punct('(')) return -1;
            if (token.is("TABLE") || token.is("VIEW")) return i;
        }
        return -1;
    }

    private static Object table(List<Token> t, int from, int number) {
        int i = from;
        if (i + 2 < t.size() && t.get(i).is("IF") && t.get(i + 1).is("NOT") && t.get(i + 2).is("EXISTS")) i += 3;
        List<String> parts = new ArrayList<>();
        i = qualifiedName(t, i, parts);
        if (parts.isEmpty() || parts.get(parts.size() - 1).isEmpty()) {
            return new Refusal(number, "CREATE TABLE 의 테이블 이름을 읽지 못했다");
        }
        String name = parts.get(parts.size() - 1);
        if (i >= t.size() || !t.get(i).punct('(')) {
            if (i < t.size() && t.get(i).is("AS")) {
                return new Refusal(number, "'" + name + "' 은 CREATE TABLE … AS SELECT 다 — 본문 SQL 을 가진 정의라 받지 않는다");
            }
            return new Refusal(number, "'" + name + "' 의 컬럼 목록이 없다");
        }
        int close = matching(t, i);
        List<Column> columns = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (List<Token> element : splitTopLevel(t.subList(i + 1, close))) {
            Column column = column(element);
            if (column == null) continue;
            if (!seen.add(column.name().toLowerCase(Locale.ROOT))) {
                return new Refusal(number, "'" + name + "' 에 컬럼 '" + column.name() + "' 이 두 번 있다");
            }
            columns.add(column);
        }
        if (columns.isEmpty()) {
            return new Refusal(number, "'" + name + "' 에서 컬럼을 하나도 읽지 못했다");
        }
        String comment = null;
        for (int j = close + 1; j < t.size(); j++) {
            Token token = t.get(j);
            if (token.is("AS") && j + 1 < t.size()
                    && (t.get(j + 1).is("SELECT") || t.get(j + 1).is("WITH") || t.get(j + 1).punct('('))) {
                return new Refusal(number, "'" + name + "' 은 CREATE TABLE … AS SELECT 다 — 본문 SQL 을 가진 정의라 받지 않는다");
            }
            if (token.is("COMMENT")) {
                int k = j + 1;
                if (k < t.size() && t.get(k).punct('=')) k++;
                if (k < t.size() && t.get(k).kind() == Kind.STRING) comment = t.get(k).text();
            }
        }
        String schema = parts.size() >= 2 ? emptyToNull(parts.get(parts.size() - 2)) : null;
        String database = parts.size() >= 3 ? emptyToNull(parts.get(parts.size() - 3)) : null;
        return new Table(number, database, schema, name, comment, List.copyOf(columns));
    }

    private static Column column(List<Token> element) {
        if (element.isEmpty()) return null;
        Token first = element.get(0);
        if (!first.name()) return null;
        if (first.kind() == Kind.WORD && TABLE_ELEMENT_NOT_COLUMN.contains(first.text().toUpperCase(Locale.ROOT))) {
            return null;
        }
        StringBuilder type = new StringBuilder();
        int depth = 0;
        int i = 1;
        for (; i < element.size(); i++) {
            Token token = element.get(i);
            if (depth == 0 && token.kind() == Kind.WORD) {
                String upper = token.text().toUpperCase(Locale.ROOT);
                boolean withTimeZone = upper.equals("WITH") && i + 1 < element.size()
                        && (element.get(i + 1).is("TIME") || element.get(i + 1).is("LOCAL"));
                if (upper.equals("WITH") && !withTimeZone) break;
                if (COLUMN_CLAUSE.contains(upper)) break;
            }
            if (token.punct('(')) depth++;
            if (token.punct(')')) depth--;
            appendTypeToken(type, token);
        }
        String comment = null;
        for (int j = i; j + 1 < element.size(); j++) {
            if (element.get(j).is("COMMENT") && element.get(j + 1).kind() == Kind.STRING) {
                comment = element.get(j + 1).text();
            }
        }
        return new Column(first.text(), type.isEmpty() ? null : type.toString(), comment);
    }

    private static void appendTypeToken(StringBuilder type, Token token) {
        if (token.kind() == Kind.PUNCT) {
            type.append(token.text());
            return;
        }
        if (!type.isEmpty()) {
            char last = type.charAt(type.length() - 1);
            if (last != '(' && last != ',') type.append(' ');
        }
        type.append(token.text());
    }

    // COMMENT ON TABLE t IS '…' · COMMENT ON COLUMN t.c IS '…' — 같은 붙여 넣기 안의 테이블에만 붙는다.
    private static boolean readCommentOn(List<Token> t, Map<String, String> tableComments,
                                         Map<String, String> columnComments) {
        boolean isTable = t.get(2).is("TABLE");
        boolean isColumn = t.get(2).is("COLUMN");
        if (!isTable && !isColumn) return false;
        List<String> parts = new ArrayList<>();
        int i = qualifiedName(t, 3, parts);
        if (i + 1 >= t.size() || !t.get(i).is("IS") || t.get(i + 1).kind() != Kind.STRING) return false;
        String text = t.get(i + 1).text();
        if (isTable && !parts.isEmpty()) {
            tableComments.put(lower(parts.get(parts.size() - 1)), text);
            return true;
        }
        if (isColumn && parts.size() >= 2) {
            columnComments.put(lower(parts.get(parts.size() - 2)) + "." + lower(parts.get(parts.size() - 1)), text);
            return true;
        }
        return false;
    }

    private static Table attachComments(Table table, Map<String, String> tableComments,
                                        Map<String, String> columnComments) {
        String tableKey = lower(table.name());
        String comment = table.comment() != null ? table.comment() : tableComments.get(tableKey);
        List<Column> columns = table.columns().stream()
                .map(c -> c.comment() != null ? c
                        : new Column(c.name(), c.type(), columnComments.get(tableKey + "." + lower(c.name()))))
                .toList();
        return new Table(table.statement(), table.database(), table.schema(), table.name(), comment, columns);
    }

    private static int qualifiedName(List<Token> t, int from, List<String> parts) {
        int i = from;
        while (i < t.size()) {
            if (t.get(i).name()) {
                parts.add(t.get(i).text());
                i++;
            } else if (t.get(i).punct('.')) {
                // db..table (SQL Server) — 빈 마디도 자리를 지킨다. 점은 아래에서 구분자로 먹는다.
                parts.add("");
            } else {
                break;
            }
            if (i >= t.size() || !t.get(i).punct('.')) break;
            i++;
        }
        return i;
    }

    private static int matching(List<Token> t, int open) {
        int depth = 0;
        for (int i = open; i < t.size(); i++) {
            if (t.get(i).punct('(')) depth++;
            if (t.get(i).punct(')') && --depth == 0) return i;
        }
        return t.size();
    }

    private static List<List<Token>> splitTopLevel(List<Token> tokens) {
        List<List<Token>> out = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        int depth = 0;
        for (Token token : tokens) {
            if (token.punct('(')) depth++;
            if (token.punct(')')) depth--;
            if (depth == 0 && token.punct(',')) {
                out.add(current);
                current = new ArrayList<>();
            } else {
                current.add(token);
            }
        }
        out.add(current);
        return out;
    }

    private static List<List<Token>> split(List<Token> tokens) {
        List<List<Token>> out = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        for (Token token : tokens) {
            if (token.kind() == Kind.END) {
                if (!current.isEmpty()) out.add(current);
                current = new ArrayList<>();
            } else {
                current.add(token);
            }
        }
        if (!current.isEmpty()) out.add(current);
        return out;
    }

    // 문장 끝(END)은 ';', 그리고 한 줄에 홀로 선 '/'(SQL*Plus)·GO(SQL Server batch) 다 — DDL 추출 도구가 쓰는 구분자들.
    private static List<Token> tokenize(String s) {
        List<Token> out = new ArrayList<>();
        int n = s.length();
        int i = 0;
        boolean lineStart = true;
        while (i < n) {
            char c = s.charAt(i);
            if (lineStart) {
                int eol = s.indexOf('\n', i);
                String line = s.substring(i, eol < 0 ? n : eol).strip();
                if (line.equals("/") || line.equalsIgnoreCase("GO")) {
                    out.add(new Token(Kind.END, ";"));
                    i = eol < 0 ? n : eol + 1;
                    continue;
                }
                lineStart = false;
            }
            if (c == '\n') {
                lineStart = true;
                i++;
            } else if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '-' && i + 1 < n && s.charAt(i + 1) == '-') {
                int eol = s.indexOf('\n', i);
                i = eol < 0 ? n : eol;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else if (c == '\'') {
                StringBuilder sb = new StringBuilder();
                i = quoted(s, i, '\'', sb);
                out.add(new Token(Kind.STRING, sb.toString()));
            } else if (c == '"' || c == '`') {
                StringBuilder sb = new StringBuilder();
                i = quoted(s, i, c, sb);
                out.add(new Token(Kind.QUOTED, sb.toString()));
            } else if (c == '[') {
                int end = s.indexOf(']', i + 1);
                out.add(new Token(Kind.QUOTED, s.substring(i + 1, end < 0 ? n : end)));
                i = end < 0 ? n : end + 1;
            } else if (c == ';') {
                out.add(new Token(Kind.END, ";"));
                i++;
            } else if (Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#' || c == '@') {
                int start = i;
                while (i < n) {
                    char d = s.charAt(i);
                    if (!(Character.isLetterOrDigit(d) || d == '_' || d == '$' || d == '#' || d == '@')) break;
                    i++;
                }
                out.add(new Token(Kind.WORD, s.substring(start, i)));
            } else {
                out.add(new Token(Kind.PUNCT, String.valueOf(c)));
                i++;
            }
        }
        return out;
    }

    // 닫는 따옴표를 두 번 쓰면 글자 하나다 ('it''s', "a""b").
    private static int quoted(String s, int open, char quote, StringBuilder sb) {
        int i = open + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == quote) {
                if (i + 1 < s.length() && s.charAt(i + 1) == quote) {
                    sb.append(quote);
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            sb.append(c);
            i++;
        }
        return i;
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
