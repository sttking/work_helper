package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Semantic Layer 식별자 해석의 단일 진실 원천 — entity 와 manifest map 양쪽 오버로드를 둬서
 * 직렬화하는 쪽과 소비하는 쪽이 같은 규칙을 쓰게 한다.
 *
 * <p>⚠️ <b>semantic table 축과 semantic column 축의 우선순위가 서로 반대다.</b> 이름이 비슷해 섞어 쓰기 쉽다.
 * <ul>
 *   <li><b>semantic table</b>({@code forTable}, {@code indexTables}, {@link #resolveTable}) —
 *       <b>논리 name 우선</b>, 물리 tableName 폴백. name 이 version 안에서 유일한 반면
 *       tableName 은 소스가 둘이면 겹칠 수 있기 때문이다.</li>
 *   <li><b>semantic column</b>({@link #resolveColumn}) — <b>물리 column 우선</b>, name 폴백.
 *       semantic column 은 semantic table 안에 살아 소스가 이미 정해져 있다.</li>
 * </ul>
 * semantic table 축의 물리 폴백은 <b>모호하면 답하지 않는다</b> — 같은 tableName 이 소스 둘에(또는 한 소스의
 * schema 둘에) 있으면 identifier 만으로 고를 수 없다. 테이블을 아는 호출자는 {@link SemanticTablePhysicalTables} 를 쓸 것.
 *
 * <p>expression/join 축({@link #resolveExpression}/{@link #resolveJoin})의 식별자는 name 이고
 * {@code (version_id, name)} 에 DB unique 제약이 있어 0..1 건이다.
 */
@Slf4j
public final class SemanticIdentityHelper {

    private SemanticIdentityHelper() {}

    // ===== expression / join identity (= name) =====

    /** name identity 정규화 — 바깥 공백만 제거. blank 는 null(= identity 없음). */
    public static String normalizeName(String name) {
        if (name == null) return null;
        String trimmed = name.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * name 동일성 판정. 정규화 후 <b>case-sensitive</b> 비교다 — {@code [[Name]]} 인용이 대소문자까지 같은
     * 이름을 가리키므로 대소문자만 다른 둘은 서로 다른 항목이다.
     */
    public static boolean nameEquals(String a, String b) {
        return Objects.equals(normalizeName(a), normalizeName(b));
    }

    /**
     * 옛 expr 지문 이행({@code SlExprFingerprintBackfillMigration})이 쓰는 정규화 — 바깥 공백만 제거.
     * 이미 배포된 changeset 이 이 메서드를 부르므로 지우지 않는다.
     */
    public static String normalizeExpr(String expr) {
        if (expr == null) return null;
        String trimmed = expr.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * versionId 안에서 name 으로 expression 을 찾는다. DB 결과를 Java 에서 다시 exact match 로 거르는 이유:
     * collation 이 case-insensitive 인 DBMS(MySQL {@code utf8mb4_*_ci}) 는 대소문자만 다른 행까지 돌려준다.
     * identity 판정의 소유권을 앱이 가져야 벤더에 무관하게 같은 결과가 나온다.
     */
    public static Optional<SemanticExpression> resolveExpression(SemanticExpressionRepository repo,
                                                                 Long versionId, String name) {
        String key = normalizeName(name);
        if (key == null) return Optional.empty();
        return repo.findByVersionIdAndName(versionId, key).filter(e -> key.equals(e.getName()));
    }

    /** {@link #resolveExpression} 의 join 판. 계약 동일. */
    public static Optional<SemanticJoin> resolveJoin(SemanticJoinRepository repo,
                                                     Long versionId, String name) {
        String key = normalizeName(name);
        if (key == null) return Optional.empty();
        return repo.findByVersionIdAndName(versionId, key).filter(j -> key.equals(j.getName()));
    }

    public static String forColumn(SemanticColumn el) {
        if (el == null) return null;
        return resolve(el.getName(), el.getColumn());
    }

    public static String forColumn(Map<String, Object> el) {
        if (el == null) return null;
        return resolve(asString(el.get("name")), asString(el.get("column")));
    }

    public static String forTable(SemanticTable m) {
        if (m == null) return null;
        return resolve(m.getName(), m.getTableName());
    }

    /**
     * manifest map의 semantic table identity. 매니페스트 구조상 tableName은 node_relation.alias 에 들어감
     * (`SlVersionSerializer.serializeTable`).
     */
    @SuppressWarnings("unchecked")
    public static String forTable(Map<String, Object> m) {
        if (m == null) return null;
        String tableNameFallback = null;
        Object nodeRelation = m.get("node_relation");
        if (nodeRelation instanceof Map<?, ?> nr) {
            tableNameFallback = asString(((Map<String, Object>) nr).get("alias"));
        }
        return resolve(asString(m.get("name")), tableNameFallback);
    }

    public static boolean columnMatches(SemanticColumn el, String identifier) {
        if (el == null || identifier == null) return false;
        if (el.getName() != null && el.getName().equalsIgnoreCase(identifier)) return true;
        return el.getColumn() != null && el.getColumn().equalsIgnoreCase(identifier);
    }

    /**
     * 함정: 물리 tableName 이 같은 semantic table 이 여럿이면 그 물리명은 그 모두에 대해 참이다. 문장 속 이름을 semantic table
     * 하나로 귀속해야 하는 자리(cascade·scope·라벨)는 {@link #tableIndex} 를 쓸 것.
     */
    public static boolean tableMatches(SemanticTable m, String identifier) {
        if (m == null || identifier == null) return false;
        if (m.getName() != null && m.getName().equalsIgnoreCase(identifier)) return true;
        return m.getTableName() != null && m.getTableName().equalsIgnoreCase(identifier);
    }

    /**
     * dto 적용 후 semantic table 의 resolved name 을 계산. update() null-passthrough 와 @PrePersist
     * tableName fallback 을 그대로 모사한다. rename cascade 가 "비운 name → tableName 자동 채움"
     * 을 trigger 로 보도록 하기 위함.
     *
     * @param semanticTable 저장 <b>전</b> 상태여야 한다
     * @param dtoName {@code null} = 변경 없음, blank = fallback trigger (둘을 구분한다)
     */
    public static String resolveNextTableName(SemanticTable semanticTable, String dtoName, String dtoTableName) {
        if (semanticTable == null) return null;
        String current = forTable(semanticTable);
        if (dtoName == null) return current;
        if (!dtoName.isBlank()) return dtoName;
        String table = dtoTableName != null ? dtoTableName : semanticTable.getTableName();
        return (table != null && !table.isBlank()) ? table : current;
    }

    /**
     * dto 적용 후 semantic column 의 resolved name 을 계산. update() null-passthrough 와 @PrePersist
     * column fallback 을 그대로 모사. updateColumn 흐름에서 column 은 변경 안 되므로 semanticColumn.column
     * 을 직접 참조한다.
     *
     * @param semanticColumn 저장 <b>전</b> 상태여야 한다
     * @param dtoName {@code null} = 변경 없음, blank = fallback trigger (둘을 구분한다)
     */
    public static String resolveNextColumnName(SemanticColumn semanticColumn, String dtoName) {
        if (semanticColumn == null) return null;
        String current = forColumn(semanticColumn);
        if (dtoName == null) return current;
        if (!dtoName.isBlank()) return dtoName;
        String column = semanticColumn.getColumn();
        return (column != null && !column.isBlank()) ? column : current;
    }

    /**
     * 양방향 식별자(logical name / 물리 tableName) 모두로 semantic table 을 찾을 수 있는 in-memory 인덱스.
     * 검증·cascade 처럼 manifest 전체를 미리 적재해 둘 때 쓴다.
     *
     * <p>계약: {@link #resolveTable} 과 같은 답을 준다 — name 이 이기고, 물리 tableName 은
     * <b>그 이름을 든 semantic table 이 하나일 때만</b> 들어간다. 같은 물리명이 둘 이상이면(소스가 다르든 schema 가
     * 다르든) 어느 쪽을 넣어도 틀리므로 <b>둘 다 안 넣는다</b>(옛 판은 putIfAbsent 로 한쪽을 조용히 버렸다).
     */
    public static Map<String, SemanticTable> indexTables(Collection<SemanticTable> semanticTables) {
        Map<String, SemanticTable> idx = new HashMap<>();
        if (semanticTables == null) return idx;
        Map<String, Long> physicalCounts = new HashMap<>();
        for (SemanticTable m : semanticTables) {
            if (m == null || m.getTableName() == null || m.getTableName().isBlank()) continue;
            physicalCounts.merge(m.getTableName(), 1L, Long::sum);
        }
        for (SemanticTable m : semanticTables) {
            if (m == null) continue;
            if (m.getName() != null && !m.getName().isBlank()) {
                idx.putIfAbsent(m.getName(), m);
            }
        }
        for (SemanticTable m : semanticTables) {
            if (m == null) continue;
            String table = m.getTableName();
            if (table == null || table.isBlank()) continue;
            if (physicalCounts.get(table) > 1) continue;
            idx.putIfAbsent(table, m);
        }
        return idx;
    }

    /**
     * 문장 속 이름 → semantic table 하나. {@link #resolveTable} 과 같은 규칙을 메모리에서 대소문자 무시로 건다 — 논리 name
     * 이 이기고, 물리 tableName 은 그 이름을 든 semantic table 이 목록에 하나일 때만 답한다.
     *
     * <p>함정: 물리명이 여러 semantic table 에 걸리면(다른 소스, 또는 같은 소스의 다른 schema) 어느 semantic table 로도 풀지
     * 않는다. "그 모두를 가리킨다" 로 읽으면 한 semantic table 을 지울 때 다른 테이블을 딛는 expression·join 까지 걷힌다.
     *
     * @param semanticTables 한 version 의 semantic table 전부여야 한다 — 일부만 주면 모호한 물리명이 유일해 보인다
     */
    public static TableIndex tableIndex(Collection<SemanticTable> semanticTables) {
        Map<String, SemanticTable> byName = new HashMap<>();
        Set<String> ambiguous = new HashSet<>();
        Map<String, List<SemanticTable>> byTable = new HashMap<>();
        if (semanticTables != null) {
            for (SemanticTable m : semanticTables) {
                if (m == null) continue;
                String name = lower(m.getName());
                if (name != null) {
                    SemanticTable prev = byName.putIfAbsent(name, m);
                    // 대소문자만 다른 논리 이름 둘 — 어느 쪽인지 정할 수 없다.
                    if (prev != null && !sameTable(prev, m)) ambiguous.add(name);
                }
                String table = lower(m.getTableName());
                if (table != null) byTable.computeIfAbsent(table, k -> new ArrayList<>()).add(m);
            }
        }
        byName.keySet().removeAll(ambiguous);
        Map<String, SemanticTable> byKey = new HashMap<>(byName);
        for (Map.Entry<String, List<SemanticTable>> e : byTable.entrySet()) {
            String table = e.getKey();
            if (byKey.containsKey(table) || ambiguous.contains(table)) continue;
            if (e.getValue().size() == 1) {
                byKey.put(table, e.getValue().get(0));
            } else {
                ambiguous.add(table);
            }
        }
        return new TableIndex(byKey, ambiguous);
    }

    /** {@link #tableIndex} 의 결과. 키는 소문자다. */
    public static final class TableIndex {
        private final Map<String, SemanticTable> byKey;
        private final Set<String> ambiguous;

        private TableIndex(Map<String, SemanticTable> byKey, Set<String> ambiguous) {
            this.byKey = byKey;
            this.ambiguous = ambiguous;
        }

        public Optional<SemanticTable> resolve(String identifier) {
            String key = lower(identifier);
            return key == null ? Optional.empty() : Optional.ofNullable(byKey.get(key));
        }

        /** 그 이름이 바로 이 semantic table 로 풀리는가. */
        public boolean refersTo(String identifier, SemanticTable semanticTable) {
            if (semanticTable == null) return false;
            return resolve(identifier).map(m -> sameTable(m, semanticTable)).orElse(false);
        }

        /** 이름을 든 semantic table 이 둘 이상이라 어느 semantic table 로도 풀지 않은 이름인가. */
        public boolean isAmbiguous(String identifier) {
            String key = lower(identifier);
            return key != null && ambiguous.contains(key);
        }

        /** 풀리는 이름 전부(소문자) — 진단 로그용. */
        public Set<String> keys() {
            return Collections.unmodifiableSet(byKey.keySet());
        }
    }

    private static boolean sameTable(SemanticTable a, SemanticTable b) {
        if (a == b) return true;
        return a.getTableId() != null && a.getTableId().equals(b.getTableId());
    }

    private static String lower(String value) {
        return value == null || value.isBlank() ? null : value.toLowerCase(Locale.ROOT);
    }

    /**
     * 이 semantic table 의 논리 name 이 <b>다른</b> semantic table 의 물리 tableName 을 가리는지 — 가리면 그 semantic table 을 준다.
     *
     * <p>계약: 후보는 아직 저장 전이어도 된다. {@code selfTableId} 가 null 이면 신규다.
     * {@code name} 이 blank 면 {@code tableName} 폴백을 적용해 판정한다({@link #forTable} 과 같은 규칙).
     *
     * <p><b>왜 막아야 하나</b>: semantic table 축의 식별자 해석은 논리 name 우선이라(클래스doc), 어떤 semantic table 의
     * 논리 name 이 다른 semantic table 의 물리 tableName 과 같으면 <b>물리 테이블을 가리켜 쓴 문장이 조용히 다른
     * semantic table 로 풀린다</b>. 이름 해소는 schema 없는 물리 이름도 받아 주므로
     * 특히 직격이다. 겹침이 없어야 전개가 멱등해지고, 그래야 저장된 SQL(gold / savedSql)을 실행 시점에
     * 다시 전개해도 같은 것을 가리킨다.
     *
     * <p><b>폴백 이름은 겹침이 아니다</b>: name 을 비워 tableName 으로 채워진 semantic table(= import 기본값)이
     * 다른 소스나 같은 소스의 다른 schema 에 있는 동명 테이블과 마주치는 것은 물리 축의 정상 상태다 — 물리
     * 테이블은 {@code (소스, database, schema, table)} 로 갈리므로 테이블 이름만 같은 semantic table 은 둘 다 설 수 있다.
     * 그래서 후보 자신의 tableName 과 같은 이름은 판정에서 제외한다. 여기서 잡는 것은 <b>운영자가 따로 고른
     * 논리 이름</b>뿐이다.
     */
    public static Optional<SemanticTable> findTableNameShadowConflict(
            Collection<SemanticTable> versionTables, Long selfTableId, String name, String tableName) {
        if (versionTables == null) return Optional.empty();
        String logical = resolve(name, tableName);

        for (SemanticTable other : versionTables) {
            if (other == null) continue;
            if (selfTableId != null && selfTableId.equals(other.getTableId())) continue;

            // 방향 1 — 내 논리 이름이 남의 물리 이름을 가린다.
            if (logical != null && !equalsIgnoreCase(logical, tableName)
                    && equalsIgnoreCase(logical, other.getTableName())) {
                return Optional.of(other);
            }
            // 방향 2 — 남의 논리 이름이 내 물리 이름을 가린다. 새 semantic table 이 들어오는 순간에도
            // 잡으려면 양방향이어야 한다(상대는 이미 저장돼 있어 자기 저장 시점 검사를 지났다).
            String otherLogical = forTable(other);
            if (otherLogical != null && !equalsIgnoreCase(otherLogical, other.getTableName())
                    && equalsIgnoreCase(otherLogical, tableName)) {
                return Optional.of(other);
            }
        }
        return Optional.empty();
    }

    private static boolean equalsIgnoreCase(String a, String b) {
        return a != null && b != null && a.equalsIgnoreCase(b);
    }

    /**
     * semantic column 도 양방향(name / 물리 column) 으로 lookup 가능한 in-memory 인덱스. 한 semantic table 의
     * semantic column 들끼리만 모아 호출하는 게 의미적으로 안전 — 다른 semantic table 의 동명 column 과 섞이지
     * 않도록 호출자가 semantic table 단위로 분리해서 사용한다.
     */
    public static Map<String, SemanticColumn> indexColumns(Collection<SemanticColumn> semanticColumns) {
        Map<String, SemanticColumn> idx = new HashMap<>();
        if (semanticColumns == null) return idx;
        for (SemanticColumn e : semanticColumns) {
            if (e == null) continue;
            if (e.getName() != null && !e.getName().isBlank()) {
                idx.putIfAbsent(e.getName(), e);
            }
            if (e.getColumn() != null && !e.getColumn().isBlank()) {
                idx.putIfAbsent(e.getColumn(), e);
            }
        }
        return idx;
    }

    /**
     * SQL 분석이 돌려준 references.tables() 안에 주어진 semantic table 이 들어 있는지를
     * 양방향(name / tableName) 으로 검사. 이름 해소가 alias 를 풀어 물리 tableName 을 돌려주지만,
     * 호출자 코드는 semantic table 식별자를 단일 문자열로만 들고 있을 수 있어 일관 비교를 한 곳에 모은다.
     *
     * <p>함정: {@link #tableMatches} 와 같다 — 물리명이 여러 semantic table 에 걸리면 그 모두에 참이다.
     */
    public static boolean tablesContainsTable(Collection<String> tables, SemanticTable semanticTable) {
        if (tables == null || semanticTable == null) return false;
        String name = semanticTable.getName();
        String tableName = semanticTable.getTableName();
        for (String t : tables) {
            if (t == null) continue;
            if (name != null && !name.isBlank() && name.equalsIgnoreCase(t)) return true;
            if (tableName != null && !tableName.isBlank() && tableName.equalsIgnoreCase(t)) return true;
        }
        return false;
    }

    /**
     * versionId 안에서 identifier 로 semantic table 을 lookup. <b>논리 name 우선</b>, 없으면 물리 tableName
     * fallback. agent 가 어느 식별자를 보내든 동일 semantic table 로 해석.
     *
     * <p>계약: 물리 fallback 이 2건 이상이면 <b>빈 값</b>을 준다 — 어느 테이블인지 identifier 만으로는
     * 정할 수 없기 때문이다. 테이블을 아는 호출자는 {@link SemanticTablePhysicalTables} 를 쓴다.
     *
     * <p>함정: 우선순위가 v1.6.0~v2.9.1 과 반대다. 물리명은 소스가 둘이면 겹칠 수 있고 논리 name 은
     * version 안에서 유일하므로, 유일한 쪽을 먼저 본다.
     */
    public static Optional<SemanticTable> resolveTable(SemanticTableRepository tableRepository,
                                                       Long versionId, String identifier) {
        if (identifier == null || identifier.isBlank()) return Optional.empty();
        Optional<SemanticTable> byName = tableRepository.findByVersionIdAndName(versionId, identifier);
        if (byName.isPresent()) return byName;
        return resolveTableByTableName(tableRepository, versionId, identifier);
    }

    /**
     * 소스와 물리 tableName 으로 semantic table 을 lookup. {@code sourceId} 가 없으면 소스를 안 나르는 옛 호출자라
     * tableName 만으로 떨어진다.
     *
     * <p>계약: 그 소스 안에서 2건 이상(schema·database 만 다른 동명 테이블)이면 빈 값 — 아무거나 고르면
     * 다른 테이블의 semantic table 을 덮어쓴다. schema 를 아는 호출자는 {@link SemanticTablePhysicalTables} 를 쓸 것.
     */
    public static Optional<SemanticTable> resolveTableInSource(SemanticTableRepository tableRepository,
                                                               Long versionId, Long sourceId, String tableName) {
        if (tableName == null || tableName.isBlank()) return Optional.empty();
        if (sourceId == null) return resolveTableByTableName(tableRepository, versionId, tableName);
        List<SemanticTable> hits = tableRepository.findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(
                versionId, sourceId, tableName);
        if (hits.size() > 1) {
            log.warn("Ambiguous physical table name in source: versionId={}, sourceId={}, tableName='{}', schemas={}",
                    versionId, sourceId, tableName, hits.stream().map(SemanticTable::getSchemaName).toList());
            return Optional.empty();
        }
        return hits.stream().findFirst();
    }

    /**
     * 물리 tableName <b>만</b>으로 semantic table 을 lookup — 논리 name 폴백이 없다. 소스를 안 드는 호출자용.
     *
     * <p>계약: 2건 이상이면 빈 값. 아무거나 고르면 다른 테이블의 semantic table 을 덮어쓴다.
     * 소스를 들 수 있으면 {@link #resolveTableInSource} 를 쓸 것.
     */
    public static Optional<SemanticTable> resolveTableByTableName(SemanticTableRepository tableRepository,
                                                                  Long versionId, String tableName) {
        if (tableName == null || tableName.isBlank()) return Optional.empty();
        List<SemanticTable> hits = tableRepository.findAllByVersionIdAndTableNameIgnoreCase(versionId, tableName);
        if (hits.size() > 1) {
            log.warn("Ambiguous physical table name: versionId={}, tableName='{}', sources={}",
                    versionId, tableName,
                    hits.stream().map(SemanticTable::getUniverseSourceId).toList());
            return Optional.empty();
        }
        return hits.isEmpty() ? Optional.empty() : Optional.of(hits.get(0));
    }

    /**
     * semantic table 안에서 identifier 로 semantic column 을 lookup. 물리 column 우선, 없으면 wrapper semantic column 의 name fallback.
     */
    public static Optional<SemanticColumn> resolveColumn(SemanticColumnRepository columnRepository,
                                                           Long versionId, Long tableId, String identifier) {
        if (identifier == null || identifier.isBlank()) return Optional.empty();
        Optional<SemanticColumn> hit = columnRepository
                .findByVersionIdAndTableIdAndColumnIgnoreCase(versionId, tableId, identifier);
        if (hit.isPresent()) return hit;
        return columnRepository.findByVersionIdAndTableIdAndName(versionId, tableId, identifier);
    }

    /**
     * version 의 모든 semantic table 에서 {@link #resolveColumn} 과 같은 규칙으로 semantic column 을 찾아 tableId 로 준다.
     * table 마다 {@link #resolveColumn} 을 부르면 semantic table 수의 두 배만큼 query 가 나가서 version 단위 두 번으로 묶었다.
     */
    public static Map<Long, SemanticColumn> resolveColumnInEveryTable(SemanticColumnRepository columnRepository,
                                                                      Long versionId, String identifier) {
        if (identifier == null || identifier.isBlank()) return Map.of();
        Map<Long, SemanticColumn> byTableId = new HashMap<>();
        for (SemanticColumn c : columnRepository.findAllByVersionIdAndColumnIgnoreCase(versionId, identifier)) {
            byTableId.putIfAbsent(c.getTableId(), c);
        }
        for (SemanticColumn c : columnRepository.findAllByVersionIdAndName(versionId, identifier)) {
            byTableId.putIfAbsent(c.getTableId(), c);
        }
        return byTableId;
    }

    /**
     * (테이블, 컬럼) identifier 가 가리킬 수 있는 semantic column 후보 전부 — semantic 이름도 물리 이름도 받는다.
     * 테이블이 없으면 version 의 모든 semantic table, 논리 name 이 맞으면 그 semantic table 하나, 아니면 물리 tableName 이
     * 맞은 semantic table 전부에서 {@link #resolveColumn} 의 규칙으로 찾는다.
     *
     * <p>계약: {@link #resolveTable} 과 달리 물리 tableName 이 여럿에 걸려도 비우지 않고 후보로 다 준다 — 하나를 고르지 않고
     * 후보 전부에 같은 선언이 있는지 보는 호출자용이다. 하나를 골라야 하는 호출자는 쓰지 말 것.
     */
    public static Collection<SemanticColumn> resolveColumnCandidates(SemanticTableRepository tableRepository,
                                                                     SemanticColumnRepository columnRepository,
                                                                     Long versionId, String table, String column) {
        if (column == null || column.isBlank()) return List.of();
        if (table == null || table.isBlank()) {
            return resolveColumnInEveryTable(columnRepository, versionId, column).values();
        }
        Optional<SemanticTable> byName = tableRepository.findByVersionIdAndName(versionId, table);
        List<SemanticTable> tables = byName.isPresent()
                ? List.of(byName.get())
                : tableRepository.findAllByVersionIdAndTableNameIgnoreCase(versionId, table);
        List<SemanticColumn> candidates = new ArrayList<>();
        for (SemanticTable t : tables) {
            resolveColumn(columnRepository, versionId, t.getTableId(), column).ifPresent(candidates::add);
        }
        return candidates;
    }

    private static String resolve(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) return primary;
        if (fallback != null && !fallback.isBlank()) return fallback;
        return null;
    }

    private static String asString(Object v) {
        return v instanceof String s ? s : null;
    }
}
