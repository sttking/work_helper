package com.daquv.quvi.service.federation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.UnaryOperator;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.CodeMappingKeyResolver;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace.ColumnEquality;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace.SourceColumn;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 적재 컬럼의 계보 — "이 적재 컬럼은 어느 semantic table 의 어느 물리 컬럼에서 왔나".
 *
 * <p>수명은 적재된 temp 와 같다: {@code FederationSubstrate.close} 가 걷는다. 계보만 남으면 이미
 * 사라진 표를 가리키는 사전이 되고, 다음 Workflow 가 같은 이름의 표를 적재하면 남의 계보를 읽는다.
 *
 * <p><b>없는 것이 정상인 컬럼이 있다</b> — 집계·window·CASE 처럼 값이 변환된 표현에서 나온 컬럼은
 * 계보가 없다. 누락이 아니라 정확한 서술이다(집계된 코드값은 더 이상 코드값이 아니다).
 */
@Slf4j
@Component
public class LoadLineageRegistry {

    /**
     * @param semanticTableName      적재의 근거가 된 semantic table 이름 (물리 테이블명 아님)
     * @param physicalColumn 그 semantic table 의 물리 컬럼명 — Code Mapping columnHint 와 같은 어휘. 빈 문자열이면
     *                       "되짚었고 출처 없음" 이다({@link #recordWithoutSource})
     * @param physicalTable  그 컬럼의 실테이블. 추출 문장이 소속을 단정하지 못했으면 {@code null}
     */
    public record ColumnOrigin(String semanticTableName, String physicalColumn, String physicalTable) {

        public ColumnOrigin(String semanticTableName, String physicalColumn) {
            this(semanticTableName, physicalColumn, null);
        }
    }

    /** 조립 결과를 물리 컬럼 어휘로 옮긴 되짚기 — 역매핑이 단일 문장과 같은 판정을 하는 재료. */
    public record PhysicalTrace(Map<String, String> aliasTrace, SelectAliasTrace.Concatenations concatenations) {
    }

    /**
     * 조립 결과를 Masking 이 판정할 재료.
     *
     * @param aliasTrace 결과 헤더 → 물리 컬럼. 적재에서 맨 컬럼으로 되짚지 못한 헤더는 빈 문자열이다
     * @param reach      그 조립이 읽는 적재를 만든 추출 문장들 — 조립 문장은 물리 컬럼을 짚지 않아, 민감 컬럼에 닿았는지는
     *                   이것까지 본다. 읽는 적재에 기록이 없으면 {@code null}
     */
    public record MaskingTrace(Map<String, String> aliasTrace, String reach) {
    }

    /**
     * 적재를 만든 추출에 걸린 셰이핑 — 조립 문장은 적재 이름만 짚어 셰이핑을 지나지 않으므로, 그 결과의 고지와 규칙 이름표는
     * 이것에서만 나온다.
     *
     * @param applied     읽는 적재 중 하나라도 셰이핑된 추출의 것인가
     * @param distortions 추출 문장에서 셰이핑된 source 가 결과의 의미를 뒤집던 자리들
     */
    public record AccessFacts(boolean applied, Set<String> distortions, List<AccessShaper.AppliedRule> rules) {
    }

    // 적재 하나의 Masking 재료. origins 는 추출의 Masking 되짚기(함수·CASE 를 거친 자리가 빠진 것)라 계보(역매핑 재료)와 따로 둔다 —
    // 계보는 NVL·SUBSTR 을 지나 되짚어, COALESCE(nick_name, ssn) 으로 실은 적재 컬럼을 평문 nick_name 으로 보이게 한다.
    private record MaskingSource(String sql, Map<String, String> origins, Set<String> columns) {
    }

    /**
     * 적재 하나의 계보. 갈래마다 기록하는 자리가 달라 아직 남기지 않은 갈래는 {@code null} 이다 — 비어 있음과 갈린다
     * ({@link #toValueSources} 는 출처를 남긴 적재만 옮긴다). 갈래를 늘리면 이 record 에 단다: 적재 단위로 함께 걷혀야
     * 표가 사라진 뒤 계보 일부만 남지 않는다.
     *
     * @param origins        적재컬럼 소문자 → 출처
     * @param concatenations 적재컬럼 소문자 → 추출 문장이 이어 붙인 물리 컬럼들
     * @param changedColumns 추출 문장이 함수·CASE 등으로 값을 바꾼 적재컬럼(소문자) — 출처가 있어도 조합 코드의 조각은 아니다
     * @param equalities     추출 문장이 같다고 건 물리 컬럼 쌍
     * @param valueSources   적재컬럼 소문자 → 그 값이 나오는 원본 컬럼들 — 조립 결과의 정책명 판정 재료
     * @param access         추출에 걸린 셰이핑. 걸리지 않았으면 {@code null}
     */
    private record LoadLineage(Map<String, ColumnOrigin> origins, Map<String, List<SourceColumn>> concatenations,
            Set<String> changedColumns, List<ColumnEquality> equalities, MaskingSource masking,
            Map<String, List<String>> valueSources, AccessFacts access) {

        static final LoadLineage NONE = new LoadLineage(null, null, null, null, null, null, null);

        LoadLineage withOrigins(Map<String, ColumnOrigin> value) {
            return new LoadLineage(value, concatenations, changedColumns, equalities, masking, valueSources, access);
        }

        LoadLineage withExtraction(Map<String, List<SourceColumn>> concatValue, Set<String> changedValue,
                List<ColumnEquality> equalityValue) {
            return new LoadLineage(origins, concatValue, changedValue, equalityValue, masking, valueSources, access);
        }

        LoadLineage withMasking(MaskingSource value) {
            return new LoadLineage(origins, concatenations, changedColumns, equalities, value, valueSources, access);
        }

        LoadLineage withValueSources(Map<String, List<String>> value) {
            return new LoadLineage(origins, concatenations, changedColumns, equalities, masking, value, access);
        }

        LoadLineage withAccess(AccessFacts value) {
            return new LoadLineage(origins, concatenations, changedColumns, equalities, masking, valueSources, value);
        }
    }

    /** workflowId → (적재명 소문자 → 그 적재의 계보) */
    private final ConcurrentMap<String, Map<String, LoadLineage>> byWorkflow = new ConcurrentHashMap<>();

    private void update(String workflowId, String loadName, UnaryOperator<LoadLineage> change) {
        byWorkflow.computeIfAbsent(workflowId, k -> new ConcurrentHashMap<>())
                .compute(loadName.toLowerCase(Locale.ROOT),
                        (k, earlier) -> change.apply(earlier == null ? LoadLineage.NONE : earlier));
    }

    private Map<String, LoadLineage> loadsOf(String workflowId) {
        Map<String, LoadLineage> loads = workflowId == null ? null : byWorkflow.get(workflowId);
        return loads == null ? Map.of() : loads;
    }

    /**
     * 추출 SQL 의 {@code select_alias_trace}(적재컬럼 → 물리컬럼)를 그대로 계보로 삼는다.
     *
     * <p>값이 변환된 표현(집계·window·CASE)이 trace 에 안 실리는 것이 곧 "계보 없음"이다 — 여기서
     * 따로 판정하지 않는 이유가 그것이다. 판정을 여기 두면 적재기의 게이트와 두 벌이 되고, 두 벌은
     * 어긋난다.
     */
    public void recordFromAliasTrace(String workflowId, String loadName, String semanticTableName,
            Map<String, String> aliasTrace) {
        if (semanticTableName == null || aliasTrace == null || aliasTrace.isEmpty()) {
            return;
        }
        Map<String, ColumnOrigin> origins = new LinkedHashMap<>();
        aliasTrace.forEach((alias, physicalColumn) -> {
            if (alias != null && physicalColumn != null) {
                origins.put(alias, new ColumnOrigin(semanticTableName, physicalColumn));
            }
        });
        record(workflowId, loadName, origins);
    }

    /**
     * 실테이블 → 그 표를 짚은 semantic table 이름 — 문장이 semantic table 을 둘 이상 짚었을 때만 만든다(하나면 {@code null}:
     * 모든 컬럼이 그 하나의 것이다). 한 실테이블에 둘 이상의 semantic table 이 닿으면 어느 쪽인지 단정하지 못해 뺀다.
     *
     * @param names 이름 해소가 실테이블로 치환한 자리 — 치환 기록의 {@code from} 이 {@code route} 의 semantic table 일 때만 믿는다
     */
    public static Map<String, String> semanticTableByTable(List<SqlAnalysisService.AppliedRewrite> names,
            SqlSourceRouter.Route route) {
        List<String> semanticTableNames = route == null ? null : route.semanticTableNames();
        if (semanticTableNames == null || semanticTableNames.size() < 2) {
            return null;
        }
        Map<String, String> byTable = new LinkedHashMap<>();
        Set<String> ambiguous = new LinkedHashSet<>();
        // 이름이 이미 실테이블 이름이고 접두도 없는 semantic table 은 치환되지 않아 기록이 없다 — 소스 판정이 푼 실테이블로 소속을 잡는다.
        route.physicalTables().forEach((semantic, table) -> {
            if (table != null) {
                claim(byTable, ambiguous, tableKey(table), semantic);
            }
        });
        if (names != null) {
            for (SqlAnalysisService.AppliedRewrite rewrite : names) {
                if (!"TABLE".equals(rewrite.kind()) || rewrite.from() == null || rewrite.to() == null) {
                    continue;
                }
                String semantic = semanticTableNames.stream()
                        .filter(n -> n.equalsIgnoreCase(rewrite.from().trim()))
                        .findFirst().orElse(null);
                if (semantic != null) {
                    claim(byTable, ambiguous, tableKey(rewrite.to()), semantic);
                }
            }
        }
        ambiguous.forEach(byTable::remove);
        return byTable;
    }

    private static void claim(Map<String, String> byTable, Set<String> ambiguous, String key, String semantic) {
        String earlier = byTable.putIfAbsent(key, semantic);
        if (earlier != null && !earlier.equals(semantic)) {
            ambiguous.add(key);
        }
    }

    // 스키마·따옴표·대소문자를 뗀 맨 테이블 이름 — 치환 기록의 실테이블과 컬럼 소속의 실테이블이 같은 모양이 아니다.
    private static String tableKey(String table) {
        String name = table.substring(table.lastIndexOf('.') + 1);
        return name.replaceAll("[\"`\\[\\]]", "").trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 추출 문장의 분석으로 계보를 남긴다 — 컬럼 하나짜리 출처에 실테이블을 함께 싣고, 이어 붙인 컬럼은 그 조각들을,
     * 문장이 같다고 건 컬럼 쌍도 남긴다. 조립 결과의 조합 코드 역매핑이 이것을 읽는다.
     */
    public void recordExtraction(String workflowId, String loadName, String semanticTableName,
            Map<String, String> aliasTrace, Map<String, String> sourceTables,
            SelectAliasTrace.Concatenations concatenations) {
        recordExtraction(workflowId, loadName, semanticTableName, null, aliasTrace, sourceTables, concatenations);
    }

    /**
     * @param semanticTableByTable {@link #semanticTableByTable} 의 값 — semantic table 을 여럿 짚은 추출이 컬럼마다 그 소속을 정한다.
     *                     {@code null} 이면 모든 컬럼이 {@code semanticTableName} 소속이다. 값이 있으면 소속을 단정하지 못한
     *                     컬럼은 계보 없이 둔다
     */
    public void recordExtraction(String workflowId, String loadName, String semanticTableName,
            Map<String, String> semanticTableByTable,
            Map<String, String> aliasTrace, Map<String, String> sourceTables,
            SelectAliasTrace.Concatenations concatenations) {
        if (workflowId == null || loadName == null || semanticTableName == null) {
            return;
        }
        Map<String, ColumnOrigin> origins = new LinkedHashMap<>();
        if (aliasTrace != null) {
            aliasTrace.forEach((alias, physicalColumn) -> {
                if (alias == null || physicalColumn == null) {
                    return;
                }
                String physicalTable = sourceTables == null ? null : sourceTables.get(alias);
                String semanticTable = semanticTableByTable == null ? semanticTableName
                        : physicalTable == null ? null : semanticTableByTable.get(tableKey(physicalTable));
                if (semanticTable != null) {
                    origins.put(alias, new ColumnOrigin(semanticTable, physicalColumn, physicalTable));
                }
            });
        }
        record(workflowId, loadName, origins);
        SelectAliasTrace.Concatenations concat = concatenations == null
                ? SelectAliasTrace.Concatenations.NONE : concatenations;
        Map<String, List<SourceColumn>> parts = new LinkedHashMap<>();
        concat.byHeader().forEach((column, sources) -> parts.put(column.toLowerCase(Locale.ROOT), sources));
        List<ColumnEquality> equalities = List.copyOf(concat.equalities());
        update(workflowId, loadName, lineage -> lineage.withExtraction(parts, concat.changedHeaders(), equalities));
    }

    /**
     * 집합연산 추출의 적재 컬럼을 모두 "되짚었고 출처 없음" 으로 남긴다. 기록을 비워 두면 안 된다 — 조립 문장이
     * {@code SELECT *} 면 되짚기가 없어, 계보마저 없는 컬럼은 역매핑이 이름으로 사전을 찾는다.
     */
    public void recordWithoutSource(String workflowId, String loadName, String semanticTableName,
            List<ColumnHeader> columns) {
        if (workflowId == null || loadName == null || columns == null) {
            return;
        }
        Map<String, ColumnOrigin> origins = new LinkedHashMap<>();
        for (ColumnHeader column : columns) {
            if (column != null && column.name() != null) {
                origins.put(column.name(), new ColumnOrigin(semanticTableName, ""));
            }
        }
        record(workflowId, loadName, origins);
        update(workflowId, loadName, lineage -> lineage.withExtraction(Map.of(), Set.of(), List.of()));
    }

    /**
     * {@link #toPhysical(String, Map, Map, SelectAliasTrace.Concatenations, Set)} 에 조립 문장의 {@code *} 가 내는 컬럼을
     * 더한다 — 그 되짚기에는 {@code *} 의 헤더가 없어, 그대로 두면 역매핑이 소속 적재표를 모른 채 헤더 이름으로 출처를 찾는다.
     *
     * @param assemblySql substrate 방언으로 쓰인 조립 문장
     */
    public PhysicalTrace toPhysical(String workflowId, String assemblySql, Map<String, String> aliasTrace,
            Map<String, String> sourceTables, SelectAliasTrace.Concatenations concatenations,
            Set<String> references) {
        PhysicalTrace named = toPhysical(workflowId, aliasTrace, sourceTables, concatenations, references);
        Map<String, Map<String, String>> loads = new LinkedHashMap<>();
        Map<String, List<SourceColumn>> concatenated = new LinkedHashMap<>();
        maskingSources(workflowId, references).forEach((load, source) -> {
            Map<String, String> columns = new LinkedHashMap<>();
            for (String column : source.columns()) {
                List<SourceColumn> parts = concatenationOf(workflowId, load, column, references);
                if (parts != null) {
                    // 이어 붙인 컬럼은 물리 컬럼 하나로 적을 수 없다 — 물리 컬럼 이름과 겹치지 않는 표지로 싣고 아래에서 조각으로 되돌린다.
                    String mark = "\0" + load + "." + column;
                    concatenated.put(mark, parts);
                    columns.put(column, mark);
                } else {
                    columns.put(column, originOf(workflowId, load, column).map(ColumnOrigin::physicalColumn).orElse(""));
                }
            }
            loads.put(load, columns);
        });
        if (loads.isEmpty()) {
            return named;
        }
        Map<String, String> physicalAlias = new LinkedHashMap<>(named.aliasTrace());
        Map<String, List<SourceColumn>> byHeader = new LinkedHashMap<>(named.concatenations().byHeader());
        SelectAliasTrace.extractAssemblyStars(SqlAst.parseOne(assemblySql, Dialect.of("duckdb")), loads)
                .forEach((header, origin) -> {
                    List<SourceColumn> parts = concatenated.get(origin);
                    if (parts != null) {
                        physicalAlias.remove(header);
                        byHeader.put(header, parts);
                    } else {
                        byHeader.remove(header);
                        physicalAlias.put(header, origin);
                    }
                });
        SelectAliasTrace.Concatenations concat = named.concatenations();
        return new PhysicalTrace(physicalAlias, new SelectAliasTrace.Concatenations(byHeader, concat.equalities(),
                concat.codeValueTrace(), concat.setOperation()));
    }

    /**
     * 조립 문장의 되짚기(적재 컬럼 어휘)를 계보로 물리 컬럼 어휘로 옮긴다.
     *
     * <p>결과 헤더가 소속 적재표를 알면({@code sourceTables}) 그 적재표의 계보만 본다 — 같은 컬럼명이 적재 여럿에
     * 다른 출처로 있어도 갈린다. 소속을 모르면 조립 문장이 읽는 적재 중 그 컬럼을 든 것들이 모두 같은 출처를 줘야 옮긴다. 옮기지 못한 헤더는 빈
     * 문자열이다 — Code Mapping 을 달지 않는다.
     * 이어 붙인 헤더는 조각 하나라도 물리 컬럼으로 옮기지 못하면 싣지 않고 빈 문자열로 둔다 — 근거 없는 조각은 맞춰 볼 수 없다.
     *
     * @param sourceTables 조립 문장의 결과 헤더(소문자) → 적재표 이름. null 허용
     * @param references   조립 문장이 읽는 적재 이름들 — 같은 값이라는 근거(추출 문장의 ON·WHERE)는 이 적재들의 것만 싣는다. null 이면 싣지 않는다
     */
    public PhysicalTrace toPhysical(String workflowId, Map<String, String> aliasTrace,
            Map<String, String> sourceTables, SelectAliasTrace.Concatenations concatenations,
            Set<String> references) {
        Map<String, String> tables = sourceTables == null ? Map.of() : sourceTables;
        Map<String, String> physicalAlias = new LinkedHashMap<>();
        Map<String, List<SourceColumn>> byHeader = new LinkedHashMap<>();
        if (aliasTrace != null) {
            aliasTrace.forEach((header, loadedColumn) -> {
                String load = tables.get(header);
                List<SourceColumn> parts = concatenationOf(workflowId, load, loadedColumn, references);
                if (parts != null) {
                    byHeader.put(header, parts);
                    return;
                }
                // 계보가 없으면(값을 바꾼 표현에서 나온 컬럼, 소속을 모르는데 적재마다 출처가 다른 컬럼) 거기서 끝이다 — 적재 컬럼
                // 이름을 남기면 그 이름이 Column Hint 와 같을 때 역매핑이 이름으로 라벨을 단다. 빈 값은 "되짚었고 출처 없음" 이다.
                Optional<ColumnOrigin> origin = load == null
                        ? originOf(readLoads(workflowId, references), loadedColumn)
                        : originOf(workflowId, load, loadedColumn);
                physicalAlias.put(header, origin.map(ColumnOrigin::physicalColumn).orElse(""));
            });
        }
        SelectAliasTrace.Concatenations concat = concatenations == null
                ? SelectAliasTrace.Concatenations.NONE : concatenations;
        concat.byHeader().forEach((header, loadedParts) -> {
            List<SourceColumn> parts = new ArrayList<>();
            for (SourceColumn part : loadedParts) {
                List<SourceColumn> expanded = toPhysical(workflowId, part, references);
                if (expanded == null) {
                    // 싣지 않는 것만으로는 이 헤더가 되짚지 못한 컬럼이 돼 이름으로 단일 사전을 빌린다.
                    physicalAlias.put(header, "");
                    return;
                }
                parts.addAll(expanded);
            }
            byHeader.put(header, List.copyOf(parts));
        });
        List<ColumnEquality> equalities = new ArrayList<>(extractionEqualities(workflowId, references));
        for (ColumnEquality equality : concat.equalities()) {
            List<SourceColumn> left = toPhysical(workflowId, equality.left(), references);
            List<SourceColumn> right = toPhysical(workflowId, equality.right(), references);
            if (left != null && right != null && left.size() == 1 && right.size() == 1) {
                equalities.add(new ColumnEquality(left.get(0), right.get(0)));
            }
        }
        return new PhysicalTrace(physicalAlias,
                new SelectAliasTrace.Concatenations(byHeader, equalities, Map.of(), concat.setOperation()));
    }

    // 적재 컬럼 하나 → 물리 컬럼들. 이어 붙인 적재 컬럼이면 그 조각들, 소속 테이블까지 아는 출처면 그 하나, 아니면 null.
    // 추출이 값을 바꾼 컬럼도 null 이다 — RIGHT('00'||x, 2) 로 실은 컬럼은 계보가 x 여도 x 의 값이 아니다.
    private List<SourceColumn> toPhysical(String workflowId, SourceColumn loaded, Set<String> references) {
        List<SourceColumn> parts = concatenationOf(workflowId, loaded.table(), loaded.column(), references);
        if (parts != null) {
            return parts;
        }
        if (changedInExtraction(workflowId, loaded, references)) {
            return null;
        }
        Optional<ColumnOrigin> origin = loaded.table() == null
                ? originOf(readLoads(workflowId, references), loaded.column())
                : originOf(workflowId, loaded.table(), loaded.column());
        return origin.filter(o -> o.physicalTable() != null)
                .map(o -> List.of(new SourceColumn(o.physicalTable(), o.physicalColumn())))
                .orElse(null);
    }

    // 소속을 모르면 읽는 적재 중 하나라도 값을 바꿔 실은 컬럼일 때 그렇다고 본다.
    private boolean changedInExtraction(String workflowId, SourceColumn loaded, Set<String> references) {
        String key = loaded.column().toLowerCase(Locale.ROOT);
        Collection<LoadLineage> loads = loaded.table() == null ? readLoads(workflowId, references)
                : readLoads(workflowId, Set.of(loaded.table()));
        return loads.stream().anyMatch(load -> load.changedColumns() != null && load.changedColumns().contains(key));
    }

    // 조립 문장이 읽는 적재의 계보. 읽는 적재를 모르면(null·빈 값 — 분석하지 못한 문장) 전부다.
    private Collection<LoadLineage> readLoads(String workflowId, Set<String> references) {
        Map<String, LoadLineage> loads = loadsOf(workflowId);
        if (references == null || references.isEmpty()) {
            return loads.values();
        }
        List<LoadLineage> read = new ArrayList<>();
        for (String reference : references) {
            LoadLineage lineage = reference == null ? null : loads.get(reference.toLowerCase(Locale.ROOT));
            if (lineage != null) {
                read.add(lineage);
            }
        }
        return read;
    }

    // 적재표를 모르면 조립 문장이 읽는 적재를 훑되, 둘 이상에서 나오면 고르지 않는다 — originOf 와 같은 규칙.
    private List<SourceColumn> concatenationOf(String workflowId, String loadName, String column,
            Set<String> references) {
        if (column == null) {
            return null;
        }
        String key = column.toLowerCase(Locale.ROOT);
        if (loadName != null) {
            LoadLineage lineage = loadsOf(workflowId).get(loadName.toLowerCase(Locale.ROOT));
            return lineage == null || lineage.concatenations() == null ? null : lineage.concatenations().get(key);
        }
        List<SourceColumn> found = null;
        for (LoadLineage lineage : readLoads(workflowId, references)) {
            List<SourceColumn> hit = lineage.concatenations() == null ? null : lineage.concatenations().get(key);
            if (hit == null) {
                continue;
            }
            if (found != null && !found.equals(hit)) {
                return null;
            }
            found = hit;
        }
        return found;
    }

    // 조립 문장이 읽지 않은 적재의 근거까지 모으면 세션 내내 쌓인 무관한 추출이 조합 코드의 근거가 된다.
    private List<ColumnEquality> extractionEqualities(String workflowId, Set<String> references) {
        if (references == null) {
            return List.of();
        }
        Map<String, LoadLineage> loads = loadsOf(workflowId);
        List<ColumnEquality> all = new ArrayList<>();
        for (String reference : references) {
            LoadLineage read = reference == null ? null : loads.get(reference.toLowerCase(Locale.ROOT));
            if (read != null && read.equalities() != null) {
                all.addAll(read.equalities());
            }
        }
        return all;
    }

    /**
     * 추출 문장과 그 Masking 되짚기를 남긴다 — 조립 결과의 Masking 판정({@link #toMasking})이 읽는다. 같은 적재명이면 교체한다.
     *
     * @param extractionSql 실제로 나간 추출 문장 — 조건값을 품으므로 남기기만 하고 내보내지 않는다
     * @param maskingAliasTrace 집합연산 추출이면 비운 것 — 추출 결과를 가린 판정과 같아야 한다
     * @param columns       적재된 표의 컬럼
     */
    public void recordMasking(String workflowId, String loadName, String extractionSql,
            Map<String, String> maskingAliasTrace, List<ColumnHeader> columns) {
        if (workflowId == null || loadName == null) {
            return;
        }
        Map<String, String> origins = new LinkedHashMap<>();
        if (maskingAliasTrace != null) {
            maskingAliasTrace.forEach((alias, physicalColumn) -> {
                if (alias != null && physicalColumn != null) {
                    origins.put(alias.toLowerCase(Locale.ROOT), physicalColumn);
                }
            });
        }
        Set<String> names = new LinkedHashSet<>();
        if (columns != null) {
            for (ColumnHeader column : columns) {
                if (column != null && column.name() != null) {
                    names.add(column.name().toLowerCase(Locale.ROOT));
                }
            }
        }
        MaskingSource masking = new MaskingSource(extractionSql, origins, Set.copyOf(names));
        update(workflowId, loadName, lineage -> lineage.withMasking(masking));
    }

    /** 적재의 행을 좁힌 셰이핑을 남긴다 — {@link #accessOf} 가 읽는다. 걸리지 않았으면 남기지 않는다. */
    public void recordAccess(String workflowId, String loadName, AccessFacts access) {
        if (workflowId == null || loadName == null || access == null || !access.applied()) {
            return;
        }
        update(workflowId, loadName, lineage -> lineage.withAccess(access));
    }

    /** 이 적재들을 읽은 결과에 걸려 있는 셰이핑 — 적재마다의 사실을 모두 모은다. */
    public AccessFacts accessOf(String workflowId, Set<String> references) {
        boolean applied = false;
        Set<String> distortions = new LinkedHashSet<>();
        List<AccessShaper.AppliedRule> rules = new ArrayList<>();
        for (LoadLineage lineage : readLoads(workflowId, references)) {
            if (lineage.access() != null) {
                applied = true;
                distortions.addAll(lineage.access().distortions());
                rules.addAll(lineage.access().rules());
            }
        }
        return new AccessFacts(applied, distortions, rules);
    }

    /** 추출 결과 헤더마다 그 값이 나오는 원본 컬럼들을 남긴다 — {@link #toValueSources} 가 읽는다. 같은 적재명이면 교체한다. */
    public void recordValueSources(String workflowId, String loadName, Map<String, List<String>> valueSources) {
        if (workflowId == null || loadName == null || valueSources == null) {
            return;
        }
        Map<String, List<String>> byColumn = new LinkedHashMap<>();
        valueSources.forEach((header, sources) -> {
            if (header != null && sources != null) {
                byColumn.put(header.toLowerCase(Locale.ROOT), List.copyOf(sources));
            }
        });
        update(workflowId, loadName, lineage -> lineage.withValueSources(byColumn));
    }

    /**
     * 조립 문장의 값 출처(적재 컬럼 어휘)를 추출의 값 출처로 물리 컬럼 어휘로 옮긴다 — 정책명 판정은 Masking 과 달리 함수 인자·연산을
     * 지나 되짚는다({@code NVL(x,'-') AS a}, {@code x || y}). 출처를 남기지 않은 적재(조립 함수의 계산 표)의 컬럼은 이름 그대로 둔다.
     *
     * @param assemblyValueSources 조립 결과 헤더(소문자) → {@code 적재.컬럼} 또는 {@code 컬럼}
     * @param references           조립 문장이 읽는 적재 이름들 — 적재를 적지 않은 출처는 이 적재들에서 찾는다
     */
    public Map<String, List<String>> toValueSources(String workflowId, Map<String, List<String>> assemblyValueSources,
            Set<String> references) {
        if (assemblyValueSources == null || assemblyValueSources.isEmpty()) {
            return Map.of();
        }
        Map<String, LoadLineage> loads = loadsOf(workflowId);
        Map<String, Map<String, List<String>>> read = new LinkedHashMap<>();
        if (references != null) {
            for (String reference : references) {
                String key = reference == null ? null : reference.toLowerCase(Locale.ROOT);
                LoadLineage lineage = key == null ? null : loads.get(key);
                if (lineage != null && lineage.valueSources() != null) {
                    read.put(key, lineage.valueSources());
                }
            }
        }
        Map<String, List<String>> physical = new LinkedHashMap<>();
        assemblyValueSources.forEach((header, sources) -> {
            if (header == null || sources == null) {
                return;
            }
            Set<String> out = new LinkedHashSet<>();
            for (String source : sources) {
                out.addAll(physicalSources(read, source));
            }
            physical.put(header, List.copyOf(out));
        });
        return physical;
    }

    // `적재.컬럼` 이면 그 적재의 출처, `컬럼` 이면 그 컬럼을 든 적재 모두의 출처 — 하나를 고르면 가공한 적재가 같은 이름의 평문 적재
    // 뒤에 숨는다. 출처를 모르는 적재 컬럼은 이름 그대로 둔다(이름으로라도 판정되게).
    private static List<String> physicalSources(Map<String, Map<String, List<String>>> read, String source) {
        String lower = source.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        String column = dot < 0 ? lower : lower.substring(dot + 1);
        Collection<Map<String, List<String>>> candidates = dot < 0 ? read.values()
                : Optional.ofNullable(read.get(lower.substring(0, dot))).map(List::of).orElse(List.of());
        List<String> out = new ArrayList<>();
        for (Map<String, List<String>> load : candidates) {
            List<String> origins = load.get(column);
            if (origins != null) {
                out.addAll(origins);
            }
        }
        return out.isEmpty() ? List.of(source) : out;
    }

    /**
     * {@link #toMasking(String, Map, Map, Set)} 에 조립 문장의 {@code *} 가 내는 컬럼을 더한다 — 그 되짚기에는 {@code *} 의
     * 헤더가 없어, 그대로 두면 가공식으로 실은 적재 컬럼이 제 이름으로 판정돼 같은 이름 컬럼의 Masking Format 이 걸린다.
     *
     * @param assemblySql substrate 방언으로 쓰인 조립 문장
     */
    public MaskingTrace toMasking(String workflowId, String assemblySql, Map<String, String> maskingAliasTrace,
            Map<String, String> sourceTables, Set<String> references) {
        MaskingTrace named = toMasking(workflowId, maskingAliasTrace, sourceTables, references);
        Map<String, Map<String, String>> loads = new LinkedHashMap<>();
        maskingSources(workflowId, references).forEach((load, source) -> {
            Map<String, String> columns = new LinkedHashMap<>();
            source.columns().forEach(column -> columns.put(column, source.origins().getOrDefault(column, "")));
            loads.put(load, columns);
        });
        if (loads.isEmpty()) {
            return named;
        }
        Map<String, String> physical = new LinkedHashMap<>(named.aliasTrace());
        SelectAliasTrace.extractLoadStars(SqlAst.parseOne(assemblySql, Dialect.of("duckdb")), loads)
                .forEach((header, origin) -> {
                    // 이름을 적은 헤더와 * 가 낸 헤더가 겹치면 둘을 가를 수 없다 — 되짚지 못한 쪽이 이긴다.
                    if (origin.isEmpty()) {
                        physical.put(header, "");
                    } else {
                        physical.putIfAbsent(header, origin);
                    }
                });
        return new MaskingTrace(physical, named.reach());
    }

    /**
     * 조립 문장의 Masking 되짚기(적재 컬럼 어휘)를 추출의 Masking 되짚기로 물리 컬럼 어휘로 옮긴다.
     *
     * <p>적재 컬럼이 추출에서 맨 컬럼으로 되짚히지 않았으면(함수·CASE·집계를 거친 자리) 빈 문자열이다 — 적재 컬럼 이름을 남기면 그
     * 이름이 평문 컬럼과 같을 때 원본이 나간다. 소속 적재표를 모르는 헤더는 그 컬럼을 든 적재가 모두 같은 곳으로 되짚어야 그
     * 물리 컬럼이다. Masking 기록이 없는 적재(조립 함수의 계산 표)의 컬럼은 이름 그대로 둔다.
     *
     * @param sourceTables 조립 문장의 결과 헤더(소문자) → 적재표 이름. null 허용
     * @param references   조립 문장이 읽는 적재 이름들 — {@link MaskingTrace#reach} 를 이것으로 모은다
     */
    public MaskingTrace toMasking(String workflowId, Map<String, String> maskingAliasTrace,
            Map<String, String> sourceTables, Set<String> references) {
        Map<String, MaskingSource> read = maskingSources(workflowId, references);
        Map<String, String> tables = sourceTables == null ? Map.of() : sourceTables;
        Map<String, String> physical = new LinkedHashMap<>();
        if (maskingAliasTrace != null) {
            maskingAliasTrace.forEach((header, loadedColumn) -> {
                if (header == null || loadedColumn == null) {
                    return;
                }
                String load = tables.get(header);
                Collection<MaskingSource> candidates = load == null ? read.values()
                        : Optional.ofNullable(read.get(load.toLowerCase(Locale.ROOT))).map(List::of).orElse(List.of());
                physical.put(header, maskingOrigin(candidates, loadedColumn));
            });
        }
        StringBuilder reach = new StringBuilder();
        for (MaskingSource source : read.values()) {
            if (source.sql() != null) {
                reach.append(source.sql()).append(SensitiveMasker.STATEMENT_BREAK);
            }
        }
        return new MaskingTrace(physical, reach.length() == 0 ? null : reach.toString());
    }

    // 조립 문장이 읽는 적재 중 Masking 기록이 있는 것 — 적재명 소문자 → 재료.
    private Map<String, MaskingSource> maskingSources(String workflowId, Set<String> references) {
        Map<String, LoadLineage> loads = loadsOf(workflowId);
        Map<String, MaskingSource> read = new LinkedHashMap<>();
        if (references != null) {
            for (String reference : references) {
                String key = reference == null ? null : reference.toLowerCase(Locale.ROOT);
                LoadLineage lineage = key == null ? null : loads.get(key);
                if (lineage != null && lineage.masking() != null) {
                    read.put(key, lineage.masking());
                }
            }
        }
        return read;
    }

    // 그 컬럼을 든 적재 하나라도 되짚지 못했거나 적재마다 되짚은 곳이 다르면 빈 문자열 — 하나를 고르면 가공식으로 실은 적재가
    // 같은 이름의 평문 적재 뒤에 숨는다.
    private static String maskingOrigin(Collection<MaskingSource> candidates, String loadedColumn) {
        String key = loadedColumn.toLowerCase(Locale.ROOT);
        String found = null;
        for (MaskingSource source : candidates) {
            if (!source.columns().contains(key)) {
                continue;
            }
            String origin = source.origins().get(key);
            if (origin == null || (found != null && !found.equalsIgnoreCase(origin))) {
                return "";
            }
            found = origin;
        }
        return found != null ? found : loadedColumn;
    }

    /** 같은 적재명으로 다시 부르면 교체한다 — 적재 자체가 {@code CREATE OR REPLACE} 라 짝을 맞춘다. */
    public void record(String workflowId, String loadName, Map<String, ColumnOrigin> byColumn) {
        if (workflowId == null || loadName == null || byColumn == null || byColumn.isEmpty()) {
            return;
        }
        Map<String, ColumnOrigin> normalized = new LinkedHashMap<>();
        byColumn.forEach((column, origin) -> {
            if (column != null && origin != null) {
                normalized.put(column.toLowerCase(Locale.ROOT), origin);
            }
        });
        update(workflowId, loadName, lineage -> lineage.withOrigins(normalized));
        log.debug("[federation] 계보 기록 - workflowId={}, load={}, 컬럼 {}건",
                workflowId, loadName, normalized.size());
    }

    /** 적재 테이블을 아는 자리용. */
    public Optional<ColumnOrigin> originOf(String workflowId, String loadName, String column) {
        if (workflowId == null || loadName == null || column == null) {
            return Optional.empty();
        }
        LoadLineage lineage = loadsOf(workflowId).get(loadName.toLowerCase(Locale.ROOT));
        return lineage == null || lineage.origins() == null ? Optional.empty()
                : Optional.ofNullable(lineage.origins().get(column.toLowerCase(Locale.ROOT)));
    }

    /**
     * 소속 표를 모르는 자리용 — {@code select_alias_trace} 가 컬럼명만 주고 테이블 수식이 없어서
     * 생기는 경로다.
     *
     * <p>같은 컬럼명이 적재 둘에 있고 출처가 다르면 <b>빈 값</b>을 준다. 아무거나 고르면 다른 semantic table 의
     * Code Mapping 으로 라벨을 붙이게 되고, 그 오답은 에러 없이 값만 틀린다.
     */
    public Optional<ColumnOrigin> originOf(String workflowId, String column) {
        if (workflowId == null || column == null) {
            return Optional.empty();
        }
        return originOf(loadsOf(workflowId).values(), column);
    }

    private static Optional<ColumnOrigin> originOf(Collection<LoadLineage> loads, String column) {
        if (column == null) {
            return Optional.empty();
        }
        String key = column.toLowerCase(Locale.ROOT);
        ColumnOrigin found = null;
        for (LoadLineage lineage : loads) {
            ColumnOrigin hit = lineage.origins() == null ? null : lineage.origins().get(key);
            if (hit == null) {
                continue;
            }
            // 출처 없음은 다른 적재의 출처와 갈려도 비우지 않는다 — 비우면 역매핑이 그 컬럼을 이름으로 찾는다.
            if (hit.physicalColumn().isEmpty()) {
                return Optional.of(hit);
            }
            if (found != null && !found.equals(hit)) {
                log.debug("[federation] 계보 모호 — 적재 여럿이 같은 컬럼명을 다른 출처로 든다: {}", column);
                return Optional.empty();
            }
            found = hit;
        }
        return Optional.ofNullable(found);
    }

    /**
     * 소속 표를 모르는 가림 판정용 — 같은 컬럼명을 든 적재마다의 출처를 다 준다. 출처가 갈려도 비우지 않는다: 비우면
     * 가린 열을 다른 이름으로 실은 적재가 같은 이름의 다른 적재 뒤에 숨는다.
     */
    public List<ColumnOrigin> originsOf(String workflowId, String column) {
        if (workflowId == null || column == null) {
            return List.of();
        }
        String key = column.toLowerCase(Locale.ROOT);
        List<ColumnOrigin> out = new ArrayList<>();
        for (LoadLineage lineage : loadsOf(workflowId).values()) {
            ColumnOrigin hit = lineage.origins() == null ? null : lineage.origins().get(key);
            if (hit != null && !out.contains(hit)) {
                out.add(hit);
            }
        }
        return out;
    }

    /** 이 Workflow 에 기록된 계보가 하나도 없나 — 계보 홉을 아예 건너뛸지 판정하는 자리용. */
    public boolean isEmpty(String workflowId) {
        return loadsOf(workflowId).values().stream().noneMatch(lineage -> lineage.origins() != null);
    }

    /**
     * 이 Query Scope 의 계보를 타는 홉, 계보가 없으면 {@code null}. 조립 결과의 라벨링에만 건다 — 적재가 있는 Query Scope 의
     * 원본 문장·추출에 걸면, 결과 컬럼이 적재된 같은 이름 컬럼의 출처 사전을 빌린다.
     *
     * @param references 조립 문장이 읽는 적재 이름들 — 소속을 모르는 컬럼은 이 적재들에서만 찾는다
     */
    public CodeMappingKeyResolver.LineageHop hop(String workflowId, Set<String> references) {
        if (isEmpty(workflowId)) {
            return null;
        }
        return (loadName, column) -> loadName == null
                ? unpinnedOrigin(readLoads(workflowId, references), column)
                : originOf(workflowId, loadName, column).map(ColumnOrigin::physicalColumn).orElse(null);
    }

    // 빈 문자열은 "출처 없음", null 은 그 컬럼을 든 적재가 없음이다 — 역매핑은 null 일 때만 이름으로 찾으므로, 계보 없는 컬럼과
    // 적재마다 출처가 다른 컬럼은 null 이면 안 된다.
    private static String unpinnedOrigin(Collection<LoadLineage> loads, String column) {
        if (column == null) {
            return null;
        }
        String key = column.toLowerCase(Locale.ROOT);
        String found = null;
        for (LoadLineage lineage : loads) {
            ColumnOrigin hit = lineage.origins() == null ? null : lineage.origins().get(key);
            if (hit == null) {
                if (lineage.masking() != null && lineage.masking().columns().contains(key)) {
                    return "";
                }
                continue;
            }
            if (found != null && !found.equalsIgnoreCase(hit.physicalColumn())) {
                return "";
            }
            found = hit.physicalColumn();
        }
        return found;
    }

    /** 실패해 걷어낸 적재의 계보를 함께 지운다 — 표가 없는데 계보만 남으면 남의 이름을 읽는다. */
    public void forget(String workflowId, String loadName) {
        if (workflowId == null || loadName == null) {
            return;
        }
        Map<String, LoadLineage> loads = byWorkflow.get(workflowId);
        if (loads != null) {
            loads.remove(loadName.toLowerCase(Locale.ROOT));
        }
    }

    /** Query Scope 종료. */
    public void clear(String workflowId) {
        if (workflowId != null) {
            byWorkflow.remove(workflowId);
        }
    }

    public void clearAll() {
        byWorkflow.clear();
    }
}
