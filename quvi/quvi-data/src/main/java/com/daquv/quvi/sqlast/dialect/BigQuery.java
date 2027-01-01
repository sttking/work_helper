package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;
import java.util.Map;

/** Google BigQuery. */
public final class BigQuery extends Dialect {

    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('`')),
            true,
            Keywords.plus("ARRAY", "ASSERT_ROWS_MODIFIED", "ENUM", "EXCLUDE", "HASH",
                    "QUALIFY", "RESPECT", "STRUCT", "TABLESAMPLE", "UNNEST", "WITHIN"),
            true, false, false, false, true, true, true);

    @Override
    public String token() {
        return "bigquery";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    private static final Map<String, Integer> DATE_UNIT_ARGUMENTS = Map.ofEntries(
            Map.entry("DATE_TRUNC", 1), Map.entry("DATETIME_TRUNC", 1),
            Map.entry("TIMESTAMP_TRUNC", 1), Map.entry("TIME_TRUNC", 1),
            Map.entry("LAST_DAY", 1),
            Map.entry("DATE_DIFF", 2), Map.entry("DATETIME_DIFF", 2),
            Map.entry("TIMESTAMP_DIFF", 2), Map.entry("TIME_DIFF", 2));

    @Override
    public Map<String, Integer> dateUnitArguments() {
        return DATE_UNIT_ARGUMENTS;
    }

    @Override
    public boolean supportsLambda() {
        return true;
    }

    @Override
    public boolean quotedIdentifierIsPath() {
        return true;
    }

    @Override
    public boolean informationSchemaUnderDataset() {
        return true;
    }

    /** 이 방언에 {@code TEXT} 는 없다. 문자열 타입의 이름은 {@code STRING} 이다. */
    @Override
    public String typeName(String canonical) {
        return "TEXT".equals(canonical) ? "STRING" : canonical;
    }

    @Override
    public Folding unquotedFolding() {
        return Folding.NONE;
    }

    @Override
    public String tryCastName() {
        return "SAFE_CAST";
    }

    /**
     * 이스케이프는 역슬래시뿐이다 — {@code 'O''Brien'} 은 GoogleSQL 에서 이스케이프가 아니라 문법 오류다. 값의 모양은
     * 파서와 짝이다: 접두 없는 문자열은 이스케이프를 푼 값이고 {@code r}·{@code b} 는 따옴표 안쪽 원문이다.
     */
    @Override
    public String stringLiteral(String prefix, String value) {
        if (prefix == null) {
            return "'" + escape(value) + "'";
        }
        if (prefix.equalsIgnoreCase("r")) {
            // raw 는 원문이 곧 값이다. 홑따옴표·줄바꿈이 들었거나 역슬래시 홀수 개로 끝나면 raw 로 못 적는다.
            return rawWritable(value) ? prefix + "'" + value + "'" : "'" + escape(value) + "'";
        }
        return prefix + "'" + requote(value) + "'";
    }

    /** 역슬래시도 이스케이프해 적으므로 받는다. 제어문자는 다른 방언과 같이 받지 않는다. */
    @Override
    public String untrustedStringLiteral(String value) {
        if (value == null || hasControl(value)) {
            return null;
        }
        return stringLiteral(value);
    }

    private static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length() + 2);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\'' -> out.append("\\'");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7f) {
                        out.append(String.format("\\x%02x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    // 이스케이프된 원문을 홑따옴표 한 줄로 옮긴다 — 이스케이프 쌍은 그대로 두고 맨 따옴표·줄바꿈만 적는다.
    private static String requote(String escaped) {
        StringBuilder out = new StringBuilder(escaped.length() + 2);
        for (int i = 0; i < escaped.length(); i++) {
            char c = escaped.charAt(i);
            if (c == '\\' && i + 1 < escaped.length()) {
                out.append(c).append(escaped.charAt(++i));
            } else if (c == '\'') {
                out.append("\\'");
            } else if (c == '\n') {
                out.append("\\n");
            } else if (c == '\r') {
                out.append("\\r");
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static boolean rawWritable(String value) {
        if (value.indexOf('\'') >= 0 || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            return false;
        }
        int trailing = 0;
        for (int i = value.length() - 1; i >= 0 && value.charAt(i) == '\\'; i--) {
            trailing++;
        }
        return trailing % 2 == 0;
    }

    /** 쉼표는 CROSS JOIN 이다 — 다른 방언처럼 이름 없는 조인이 아니다. */
    @Override
    public String commaJoinKind() {
        return "CROSS";
    }
}
