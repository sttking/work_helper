package com.daquv.quvi.service.federation;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * substrate 의 DuckDB 에 없는 분포 함수를 조립 SQL 이 부를 수 있게 심는다 — 정규·t·χ²·F 의 분포 함수와 역함수, 그 바탕인
 * 정규화 불완전 베타·감마. 본문은 {@code federation/functions.sql} 이다.
 *
 * <p>DuckDB 1.0 JDBC 에는 Java UDF 등록이 없어 macro 로 심는다. 연결이 Query Scope 마다 새 in-memory DB 라 연결마다 심는다.
 */
public final class SubstrateFunctions {

    static final String RESOURCE = "federation/functions.sql";

    private static final Pattern MACRO = Pattern.compile("(?i)^CREATE\\s+OR\\s+REPLACE\\s+TEMP\\s+MACRO\\s+(\\w+)");

    private static final List<String> STATEMENTS = load();

    // 이름은 본문에서 읽는다 — 함수를 더하면 판정도 따라온다.
    private static final Set<String> NAMES = names(STATEMENTS);

    private SubstrateFunctions() {
    }

    static void install(Connection con) throws SQLException {
        try (Statement stmt = con.createStatement()) {
            for (String sql : STATEMENTS) {
                stmt.execute(sql);
            }
        }
    }

    static List<String> statements() {
        return STATEMENTS;
    }

    /**
     * 이 함수 하나라도 부르는 문장인가 — 고객 DB 에는 없는 이름이라, 부르는 문장은 substrate 에서만 돈다. 문자열·따옴표
     * 식별자·주석 안의 이름, 점 뒤의 이름, 괄호가 뒤따르지 않는 이름은 호출이 아니다.
     */
    public static boolean calledIn(String sql) {
        if (sql == null) {
            return false;
        }
        int n = sql.length();
        int i = 0;
        char previous = ' ';
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"') {
                int close = sql.indexOf(c, i + 1);
                while (close >= 0 && close + 1 < n && sql.charAt(close + 1) == c) {
                    close = sql.indexOf(c, close + 2);
                }
                i = close < 0 ? n : close + 1;
                previous = c;
                continue;
            }
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int eol = sql.indexOf('\n', i);
                i = eol < 0 ? n : eol;
                continue;
            }
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int close = sql.indexOf("*/", i + 2);
                i = close < 0 ? n : close + 2;
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int end = i;
                while (end < n && (Character.isLetterOrDigit(sql.charAt(end)) || sql.charAt(end) == '_')) {
                    end++;
                }
                int open = end;
                while (open < n && Character.isWhitespace(sql.charAt(open))) {
                    open++;
                }
                if (previous != '.' && open < n && sql.charAt(open) == '('
                        && NAMES.contains(sql.substring(i, end).toLowerCase(Locale.ROOT))) {
                    return true;
                }
                previous = sql.charAt(end - 1);
                i = end;
                continue;
            }
            if (!Character.isWhitespace(c)) {
                previous = c;
            }
            i++;
        }
        return false;
    }

    private static Set<String> names(List<String> statements) {
        Set<String> out = new LinkedHashSet<>();
        for (String sql : statements) {
            Matcher m = MACRO.matcher(sql);
            if (m.find()) {
                out.add(m.group(1).toLowerCase(Locale.ROOT));
            }
        }
        if (out.isEmpty()) {
            throw new IllegalStateException(RESOURCE + " 에서 함수 이름을 읽지 못했다");
        }
        return Set.copyOf(out);
    }

    private static List<String> load() {
        try (InputStream in = SubstrateFunctions.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(RESOURCE + " 가 classpath 에 없다");
            }
            StringBuilder body = new StringBuilder();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (!line.stripLeading().startsWith("--")) {
                    body.append(line).append('\n');
                }
            }
            List<String> out = new ArrayList<>();
            for (String sql : body.toString().split(";\n")) {
                if (!sql.isBlank()) {
                    out.add(sql.strip());
                }
            }
            return List.copyOf(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
