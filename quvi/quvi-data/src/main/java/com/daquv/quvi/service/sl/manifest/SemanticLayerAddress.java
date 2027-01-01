package com.daquv.quvi.service.sl.manifest;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Semantic Table·Semantic Column·Expression·Join 의 주소 — {@code quvi-data://<universeId>/tables/<table>},
 * {@code …/tables/<table>/columns/<column>}, {@code …/expressions/<name>}, {@code …/joins/<name>}.
 *
 * <p>계약: 이름은 Semantic Layer 의 이름 그대로(별칭·physical 이름이 아니다)이고 UTF-8 로 퍼센트 인코딩한다. 주소는 Version 도
 * Branch 도 싣지 않는다 — 읽는 사람의 Branch 에서 지금 값을 읽는다. {@link #parse} 는 {@link #table} 따위가 만든 정본 모양만 받는다:
 * 정본이 아닌 철자는 같은 대상을 가리키는 다른 문자열이 되어 인용이 갈린다.
 */
public final class SemanticLayerAddress {

    public static final String SCHEME = "quvi-data://";

    private static final String TABLES = "tables";
    private static final String COLUMNS = "columns";
    private static final String EXPRESSIONS = "expressions";
    private static final String JOINS = "joins";

    public enum Kind { TABLE, COLUMN, EXPRESSION, JOIN }

    /** @param table {@link Kind#TABLE}·{@link Kind#COLUMN} 에서만 — 그 밖에는 null */
    public record Parsed(Kind kind, long universeId, String table, String name) {}

    private SemanticLayerAddress() {}

    public static boolean serves(String uri) {
        return uri != null && uri.startsWith(SCHEME);
    }

    public static String table(long universeId, String table) {
        return root(universeId) + TABLES + "/" + encode(table);
    }

    public static String column(long universeId, String table, String column) {
        return table(universeId, table) + "/" + COLUMNS + "/" + encode(column);
    }

    public static String expression(long universeId, String name) {
        return root(universeId) + EXPRESSIONS + "/" + encode(name);
    }

    public static String join(long universeId, String name) {
        return root(universeId) + JOINS + "/" + encode(name);
    }

    /** 이 모양이 아니거나 정본 철자가 아니면 empty. */
    public static Optional<Parsed> parse(String uri) {
        if (!serves(uri)) {
            return Optional.empty();
        }
        String[] parts = uri.substring(SCHEME.length()).split("/", -1);
        if (parts.length != 3 && parts.length != 5) {
            return Optional.empty();
        }
        long universeId;
        try {
            universeId = Long.parseLong(parts[0]);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        Parsed parsed = null;
        if (parts.length == 3) {
            String name = decode(parts[2]);
            parsed = name == null ? null : switch (parts[1]) {
                case TABLES -> new Parsed(Kind.TABLE, universeId, name, name);
                case EXPRESSIONS -> new Parsed(Kind.EXPRESSION, universeId, null, name);
                case JOINS -> new Parsed(Kind.JOIN, universeId, null, name);
                default -> null;
            };
        } else if (TABLES.equals(parts[1]) && COLUMNS.equals(parts[3])) {
            String table = decode(parts[2]);
            String column = decode(parts[4]);
            parsed = table == null || column == null ? null : new Parsed(Kind.COLUMN, universeId, table, column);
        }
        if (parsed == null || !uri.equals(canonical(parsed))) {
            return Optional.empty();
        }
        return Optional.of(parsed);
    }

    private static String canonical(Parsed p) {
        return switch (p.kind()) {
            case TABLE -> table(p.universeId(), p.name());
            case COLUMN -> column(p.universeId(), p.table(), p.name());
            case EXPRESSION -> expression(p.universeId(), p.name());
            case JOIN -> join(p.universeId(), p.name());
        };
    }

    private static String root(long universeId) {
        return SCHEME + universeId + "/";
    }

    private static String encode(String name) {
        StringBuilder out = new StringBuilder();
        for (byte b : name.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            boolean unreserved = c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
                    || c == '-' || c == '.' || c == '_' || c == '~';
            if (unreserved) {
                out.append(c);
            } else {
                out.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                        .append(Character.toUpperCase(Character.forDigit(c & 0xf, 16)));
            }
        }
        return out.toString();
    }

    // '+' 는 URLDecoder 가 공백으로 읽는다 — 이 주소의 '+' 는 인코딩되어 나오므로 날것으로 온 것은 정본이 아니다.
    private static String decode(String segment) {
        if (segment.isEmpty() || segment.indexOf('+') >= 0) {
            return null;
        }
        try {
            String decoded = URLDecoder.decode(segment, StandardCharsets.UTF_8);
            return decoded.isEmpty() ? null : decoded;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
