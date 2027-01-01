package com.daquv.quvi.service.sl.columnlabel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.codemapping.CandidateTableColumnDto;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.TableScopedQueries;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * code_mapping의 user-registered columnHint를 SL의 실제 DB column 이름으로 해석한다.
 *
 * <p>Code Mapping 매칭의 anchor를 semantic column name fragment에서 DB column으로 통일하기 위한 utility.
 * column 단위로 통일하면 semantic column 이름·alias·case 차이가 SL lookup으로 흡수되어
 * 정/역방향 매칭이 결정적으로 동작한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ColumnHintResolver {

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;

    /**
     * SL semantic column 전량이 싣는 DB column 집합 — Column Hint 가 anchor 할 수 있는 column 들.
     *
     * @return versionId 가 null 이거나 semantic column 이 없으면 빈 Set.
     */
    public Set<String> buildAnchorColumns(Long versionId) {
        // 조회 실패를 빈 해석으로 접지 않는다 — 빈 해석은 "SL 이 그 column 을 안 싣는다" 와 구별되지 않아, 단일 column
        // mapping 이 전부 inert 로 빠진 bundle 이 cache 에 굳는다. 던지면 cache 에 아무것도 남지 않는다.
        LoadedColumns loaded = loadColumns(versionId);

        // semantic column name 으로 키를 잡지 않는다 — name 은 Semantic Table 안에서만 유일해, 두 Semantic Table 의 같은 이름 semantic column 이
        // 서로 다른 column 을 실으면 한쪽 column 이 anchor 에서 사라진다.
        Set<String> result = new HashSet<>();
        for (SemanticColumn e : loaded.semanticColumns()) {
            if (e.getColumn() == null || e.getColumn().isBlank()) {
                continue;
            }
            result.add(e.getColumn());
        }
        return result;
    }

    /**
     * 주어진 versionId의 활성(INCLUDED) SL semantic column 이 가리키는 DB column을 중복 없이 나열한다.
     *
     * <p>code_mapping columnHint 입력 시 자동완성 후보로 쓰인다. columnHint는 DB column 기준이므로
     * 후보도 semantic column name이 아닌 canonical column을 제공한다. EXCLUDED/DEPRECATED semantic column 은
     * 활성 SQL에 등장하지 않으므로 제외한다 ({@link SemanticColumn#getVisibility()}).
     *
     * @return INCLUDED semantic column 의 column distinct 목록 (semantic column name asc 순서 보존).
     *         versionId가 null이거나 semantic column 이 없거나 조회가 실패하면 빈 List.
     */
    public List<String> listCandidateColumns(Long versionId) {
        LoadedColumns loaded = loadColumnsOrEmpty(versionId);

        Set<String> columns = new LinkedHashSet<>();
        for (SemanticColumn e : loaded.semanticColumns()) {
            if (e.getColumn() == null || e.getColumn().isBlank() || isInactive(e)) {
                continue;
            }
            columns.add(e.getColumn());
        }
        return new ArrayList<>(columns);
    }

    /**
     * 활성 semantic column 이 가리키는 {@code 물리테이블.컬럼} 을 중복 없이 — 조합 컬럼 입력의 후보. 테이블 이름이 없는 semantic table 은 뺀다
     * (조합 컬럼은 실행 SQL 의 물리 테이블로 맞추므로 쓸 수 없는 후보다). 조회가 실패하면 빈 List.
     */
    public List<CandidateTableColumnDto> listCandidateTableColumns(Long versionId) {
        LoadedColumns loaded = loadColumnsOrEmpty(versionId);
        Map<Long, SemanticTable> byId = new HashMap<>();
        loaded.semanticTables().forEach(m -> byId.put(m.getTableId(), m));

        Map<String, CandidateTableColumnDto> out = new LinkedHashMap<>();
        for (SemanticColumn e : loaded.semanticColumns()) {
            SemanticTable semanticTable = byId.get(e.getTableId());
            if (semanticTable == null || semanticTable.getTableName() == null || semanticTable.getTableName().isBlank()
                    || e.getColumn() == null || e.getColumn().isBlank() || isInactive(e)) {
                continue;
            }
            String key = (semanticTable.getTableName() + "." + e.getColumn()).toLowerCase(Locale.ROOT);
            out.putIfAbsent(key, new CandidateTableColumnDto(semanticTable.getTableName(), e.getColumn(), semanticTable.getName()));
        }
        List<CandidateTableColumnDto> sorted = new ArrayList<>(out.values());
        sorted.sort(Comparator.comparing(CandidateTableColumnDto::tableName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(CandidateTableColumnDto::column, String.CASE_INSENSITIVE_ORDER));
        return sorted;
    }

    private record LoadedColumns(List<SemanticTable> semanticTables, List<SemanticColumn> semanticColumns) {
        private static final LoadedColumns EMPTY = new LoadedColumns(List.of(), List.of());
    }

    // inactive(EXCLUDED/DEPRECATED) semantic column 도 싣는다. 지금은 입력 자동완성 후보만 isInactive 로 거르고 anchor 는
    // 거르지 않는다 — CM-I8 은 anchor 를 active semantic column 으로 적어, 이 차이가 의도인지는 아직 정해지지 않았다.
    // 조회 실패는 던진다: 접을지는 호출자가 정한다.
    private LoadedColumns loadColumns(Long versionId) {
        if (versionId == null) {
            return LoadedColumns.EMPTY;
        }
        List<SemanticTable> semanticTables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        if (semanticTables.isEmpty()) {
            return LoadedColumns.EMPTY;
        }
        return new LoadedColumns(semanticTables, columnsOf(versionId, semanticTables));
    }

    // 자동완성 후보 두 method 만 쓴다: 조회가 실패하면 warn log 를 남기고 후보 없이 둔다(cache 에 남지 않는다). CM-A14 는
    // semantic lookup 에 catch-and-degrade 가 없다고 적어, 자동완성을 그 예외로 둘지는 아직 정해지지 않았다.
    private LoadedColumns loadColumnsOrEmpty(Long versionId) {
        try {
            return loadColumns(versionId);
        } catch (Exception ex) {
            log.warn("SL column 후보 로드 실패 (versionId={}): {}", versionId, ex.toString());
            return LoadedColumns.EMPTY;
        }
    }

    private static boolean isInactive(SemanticColumn e) {
        return e.getVisibility() != null && e.getVisibility().isInactive();
    }

    private List<SemanticColumn> columnsOf(Long versionId, List<SemanticTable> semanticTables) {
        List<Long> tableIds = semanticTables.stream().map(SemanticTable::getTableId).toList();
        return TableScopedQueries.columns(columnRepository, versionId, tableIds);
    }

    /**
     * user-registered columnHint 집합을 canonical DB column으로 해석한다.
     *
     * <p>매칭 anchor는 DB column 단일이다. columnHint가 어떤
     * semantic column 의 column 값과 정확히 일치하면 그대로 사용하고, 아니면 매핑 없음으로 둔다.
     * semantic column FQN/name substring 휴리스틱 fallback은 SMQ와 함께 폐기되어 더 이상 두지 않는다 —
     * 비결정적 매칭을 유발하고 anchor invariant를 약화시키기 때문.
     *
     * @param anchorColumns {@link #buildAnchorColumns} 결과
     * @return columnHint → column 매핑. 해석 실패한 columnHint는 결과에 포함되지 않음.
     */
    public Map<String, String> resolveColumnHintsToColumns(Set<String> columnHints, Set<String> anchorColumns) {
        if (columnHints == null || columnHints.isEmpty()
                || anchorColumns == null || anchorColumns.isEmpty()) {
            return Collections.emptyMap();
        }

        Map<String, String> result = new HashMap<>();
        for (String columnHint : columnHints) {
            if (columnHint == null || columnHint.isBlank()) continue;

            if (anchorColumns.contains(columnHint)) {
                result.put(columnHint, columnHint);
            }
        }
        return result;
    }

    /**
     * columnHint-keyed Map을 column-keyed Map으로 변환한다.
     *
     * <p>같은 column으로 해석되는 여러 columnHint의 value Map은 merge된다.
     * 동일 key에 다른 value가 있으면 마지막 항목이 이긴다 (column별 건수를 INFO 한 줄로).
     *
     * <p>column으로 해석되지 않는 columnHint는 결과에서 빠진다 — 등록 이름 그대로 키로 남기면 SL 이 싣지
     * 않은 column 도 이름만 같으면(대소문자만 다른 경우 포함) 매칭돼 inert 가 깨진다.
     *
     * @param columnHintMap columnHint → 임의 Map
     * @param columnHintToColumn columnHint → column 매핑
     * @return column-keyed Map. 입력이 비면 빈 Map.
     */
    public <V> Map<String, Map<String, V>> rekeyByColumn(
            Map<String, Map<String, V>> columnHintMap,
            Map<String, String> columnHintToColumn) {
        if (columnHintMap == null || columnHintMap.isEmpty()) {
            return Collections.emptyMap();
        }

        Map<String, Map<String, V>> result = new HashMap<>();
        // 충돌은 code 이름마다 나와 mapping 하나가 수백 건을 낼 수 있다 — 건별은 DEBUG, INFO 는 column 별 건수 한 줄.
        Map<String, Integer> conflictsByColumn = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, V>> e : columnHintMap.entrySet()) {
            String columnHint = e.getKey();
            String canonical = columnHintToColumn != null ? columnHintToColumn.get(columnHint) : null;
            if (canonical == null) {
                continue;
            }

            Map<String, V> bucket = result.computeIfAbsent(canonical, k -> new HashMap<>());
            for (Map.Entry<String, V> v : e.getValue().entrySet()) {
                V prev = bucket.put(v.getKey(), v.getValue());
                if (prev != null && !prev.equals(v.getValue())) {
                    conflictsByColumn.merge(canonical, 1, Integer::sum);
                    log.debug("Code Mapping column 통합 시 동일 name에 다른 value: column={}, name={}, prev={}, new={}",
                            canonical, v.getKey(), prev, v.getValue());
                }
            }
        }
        if (!conflictsByColumn.isEmpty()) {
            log.info("Code Mapping column 통합 시 동일 name에 다른 value — 마지막 항목 적용, column별 건수: {}",
                    conflictsByColumn);
        }
        return result;
    }
}
