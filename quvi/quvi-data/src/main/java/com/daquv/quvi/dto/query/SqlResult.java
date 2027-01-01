package com.daquv.quvi.dto.query;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * SQL 실행 결과의 <b>단일 캐리어</b> — header(컬럼명 + 소스 타입) + positional row-array.
 *
 * <p>⛔ {@code List<Map<String,Object>>} 로 되돌리지 말 것 — Map 은 세 가지를 잃는다:
 * <ul>
 *   <li><b>타입 소실</b> — result-set metadata 를 읽고도 버렸다. 이제 {@link ColumnHeader} 가 싣는다.</li>
 *   <li><b>0행 = 스키마 소실</b> — 행이 없으면 컬럼도 사라졌다.
 *       캐리어는 0행이어도 {@link #columns()} 를 보존한다({@link #empty}).</li>
 *   <li><b>중복 컬럼명 소실</b> — {@code SELECT a.id, b.id} 가 Map 키 충돌로 한 컬럼을 잃었다.
 *       positional row-array 는 둘 다 보존한다.</li>
 * </ul>
 *
 * <p>값은 JVM scalar 그대로다 — {@code BigDecimal}/{@code Timestamp}/{@code byte[]}/{@code BigInteger}.
 * null 은 자리를 지킨다(행 배열의 길이는 항상 {@code columns.size()}).
 *
 * <p><b>legacy row-object 로의 재물질화는 외부 {@code /nl2sql} wire 하나뿐</b>이며
 * {@code Nl2sqlLegacyResultAdapter} 에 갇혀 있다. 그 외 어디서도 되접지 않는다.
 *
 * @param columns 컬럼 헤더(순서 보존). 0행이어도 산다.
 * @param rows    행 — 각 행은 {@code columns.size()} 길이의 배열(positional).
 * @param sourceTruncated 소스(PROXY gateway)가 앞 행만 돌려주고 뒤에 행이 더 있다고 밝혔다 — {@code rows} 는 전체가 아니다.
 *                        행을 고쳐 새 캐리어를 만드는 곳(라벨·Masking)은 이 표시를 옮기지 않으니, 필요한 쪽은 실행 직후 읽는다
 */
public record SqlResult(List<ColumnHeader> columns, List<Object[]> rows,
                        @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean sourceTruncated) {

    public SqlResult {
        columns = columns == null ? List.of() : columns;
        // 행 리스트는 복사하지 않는다 — streaming/대량 결과에서 힙을 두 배로 쓰게 된다.
        rows = rows == null ? List.of() : rows;
    }

    public SqlResult(List<ColumnHeader> columns, List<Object[]> rows) {
        this(columns, rows, false);
    }

    /** 스키마만 있고 행이 없는 결과. 0행 성공과 "결과 없음"은 다르다. */
    public static SqlResult empty(List<ColumnHeader> columns) {
        return new SqlResult(columns, new ArrayList<>());
    }

    @JsonIgnore
    public int rowCount() {
        return rows.size();
    }

    // @JsonIgnore: 이 record 를 strict ObjectMapper(FAIL_ON_UNKNOWN_PROPERTIES=true, JsonMappers.DEFAULT)로
    // 직렬화하면 boolean getter 인 isEmpty() 가 "empty" 유령 프로퍼티로 새어나가 역직렬화가 깨진다.
    // 컴포넌트(columns/rows)만 나가도록 파생 accessor 를 전부 무시시킨다 → 항상 {columns, rows} 로 직렬화.
    @JsonIgnore
    public boolean isEmpty() {
        return rows.isEmpty();
    }

    @JsonIgnore
    public int columnCount() {
        return columns.size();
    }

    /**
     * 컬럼명 → 인덱스. <b>case-insensitive, first-match</b>.
     *
     * <p>case-insensitive 인 이유: Oracle 은 라벨을 대문자로 돌려주는데 SQL·SL·code mapping 은 소문자
     * 이름을 들고 다닌다 — 기존 코드가 이미 곳곳에서 {@code equalsIgnoreCase} 로 방어하고 있다.
     * first-match 인 이유: {@code SELECT a.id, b.id} 처럼 이름이 겹칠 수 있고, 그때 Map 캐리어는 한
     * 컬럼을 <b>잃었다</b>. 캐리어는 둘 다 보존하되 이름 조회는 앞선 것을 준다.
     *
     * @return 인덱스, 없으면 {@code -1}
     */
    public int indexOf(String columnName) {
        if (columnName == null) {
            return -1;
        }
        String target = columnName.toLowerCase(Locale.ROOT);
        for (int i = 0; i < columns.size(); i++) {
            String name = columns.get(i).name();
            if (name != null && name.toLowerCase(Locale.ROOT).equals(target)) {
                return i;
            }
        }
        return -1;
    }

    /** 컬럼명만 순서대로. 이름만 필요한 소비처(뼈대 metadata·프론트 {@code <th>})용. */
    public List<String> columnNames() {
        List<String> names = new ArrayList<>(columns.size());
        for (ColumnHeader c : columns) {
            names.add(c.name());
        }
        return names;
    }

    /** 이름으로 셀 값 조회 — 컬럼이 없으면 null. 소비처가 인덱스를 들고 다니기 어려운 경우에만. */
    public Object value(Object[] row, String columnName) {
        int idx = indexOf(columnName);
        return (idx < 0 || row == null || idx >= row.length) ? null : row[idx];
    }

    /** 헤더만 교체한 사본 — reverse code-mapping 의 컬럼 re-type 용. 행 배열은 공유한다. */
    public SqlResult withColumns(List<ColumnHeader> newColumns) {
        return new SqlResult(newColumns, rows, sourceTruncated);
    }

    /** 앞의 {@code n} 행만 (LLM 표본·프리뷰용). 행 배열 자체는 공유한다. */
    public SqlResult head(int n) {
        if (n < 0 || n >= rows.size()) {
            return this;
        }
        return new SqlResult(columns, new ArrayList<>(rows.subList(0, n)), sourceTruncated);
    }

    /** 불변 뷰 — 소비처가 실수로 행을 변형하지 못하게 할 때. */
    public SqlResult immutable() {
        return new SqlResult(Collections.unmodifiableList(columns), Collections.unmodifiableList(rows), sourceTruncated);
    }
}
