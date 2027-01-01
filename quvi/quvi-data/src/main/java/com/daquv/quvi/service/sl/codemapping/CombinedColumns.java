package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.Utf8Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Code Mapping 의 조합 컬럼 — 코드값이 여러 column 을 이어 붙인 것일 때 그 column 들과 순서.
 * 저장 표기는 {@code 테이블.컬럼} 을 쉼표로 잇는다({@code BR.BR_CD,ACCT.L_CD,PRD.S_CD}).
 *
 * <p>구분 문자는 받지 않는다 — 역매핑은 셀 값을 사전에서 그대로 찾으므로, 이어 붙일 때 넣은 문자는 값에 이미
 * 들어 있다. 순서를 보는 것은 상관없는 column 을 이어 붙인 값이 우연히 사전 키와 같아 엉뚱한 이름이 붙는 것을
 * 막기 위해서다.
 */
public final class CombinedColumns {

    // column 폭(VARCHAR(1000)). 넓히려면 changeset 이 든다. Oracle 은 이 폭이 바이트라 문자 수가 아니라 UTF-8 바이트로 잰다.
    static final int MAX_BYTES = 1000;

    private CombinedColumns() {
    }

    /** column 하나의 위치 — 테이블은 schema 없이 이름만. 비교는 대소문자를 가리지 않는다. */
    public record Part(String table, String column) {

        public boolean sameAs(String otherTable, String otherColumn) {
            return otherTable != null && otherColumn != null
                    && table.equalsIgnoreCase(otherTable) && column.equalsIgnoreCase(otherColumn);
        }

        public String key() {
            return keyOf(table, column);
        }
    }

    // 조합 컬럼 대조(CombinedColumnMatcher)가 SQL 쪽 column 과 등록된 조각을 이 한 표기로 잇는다 — 두 쪽이 따로 만들면 어긋난다.
    static String keyOf(String table, String column) {
        return table.toLowerCase(Locale.ROOT) + "." + column.toLowerCase(Locale.ROOT);
    }

    /** 저장된 값을 읽는다. 비었거나 읽을 수 없는 조각이 있으면 빈 목록 — 저장 경로가 이미 거른 값이다. */
    public static List<Part> parse(String stored) {
        if (stored == null || stored.isBlank()) {
            return List.of();
        }
        List<Part> parts = new ArrayList<>();
        for (String token : stored.split(",")) {
            Part part = partOf(token);
            if (part == null) {
                return List.of();
            }
            parts.add(part);
        }
        return parts.size() < 2 ? List.of() : List.copyOf(parts);
    }

    /**
     * 저장 전 판정과 정돈. 비면 {@code null}(조합 아님). 읽을 수 없으면 거부한다.
     *
     * <p>계약: 호출자는 "바꾸지 않음" 을 이 메서드 밖에서 가른다 — 여기 오는 빈 값은 "지운다" 다.
     */
    public static String normalize(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        List<String> tokens = new ArrayList<>();
        for (String token : input.split("[,\\n]")) {
            if (token.isBlank()) {
                continue;
            }
            Part part = partOf(token);
            if (part == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "조합 컬럼은 '테이블.컬럼' 을 쉼표로 이어 적습니다: " + token.strip());
            }
            tokens.add(part.table() + "." + part.column());
        }
        if (tokens.size() < 2) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "조합 컬럼은 둘 이상이어야 합니다. 컬럼 하나면 Column Hint 만 적습니다.");
        }
        String joined = String.join(",", tokens);
        if (Utf8Text.exceedsBytes(joined, MAX_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "조합 컬럼의 길이가 UTF-8 " + MAX_BYTES + "바이트를 넘습니다 (한글 약 " + (MAX_BYTES / 3) + "자).");
        }
        return joined;
    }

    // `schema.table.column` 이면 schema 는 버린다 — SQL 분석이 되짚는 테이블은 이름만이다.
    private static Part partOf(String token) {
        String[] segments = token.strip().split("\\.");
        if (segments.length < 2) {
            return null;
        }
        String table = unquote(segments[segments.length - 2]);
        String column = unquote(segments[segments.length - 1]);
        if (table.isEmpty() || column.isEmpty() || table.contains(" ") || column.contains(" ")) {
            return null;
        }
        return new Part(table, column);
    }

    private static String unquote(String segment) {
        String s = segment.strip();
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("[") && s.endsWith("]"))
                || (s.startsWith("`") && s.endsWith("`")))) {
            s = s.substring(1, s.length() - 1).strip();
        }
        return s;
    }
}
