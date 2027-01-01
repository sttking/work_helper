package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 감시 대상 후보와 그 워터마크 식을 Semantic Layer 에서 뽑아 준다 — 사용자는 테이블만 고른다.
 *
 * <p>사용자에게 SQL 조각을 타이핑시키지 않는 것이 요점이다. 테이블 이름을 손으로 쓰면 오타가
 * 실행 시점(그것도 백그라운드 tick)에야 드러나고, 워터마크 식을 손으로 쓰면 그 사람이 컬럼 타입과
 * 인덱스 유무를 알아야 한다. 둘 다 Semantic Layer 에 이미 있는 사실이다.
 *
 * <p>후보는 <b>그 보고서가 실제로 읽는 테이블</b>이다 — dataset 전부의 SQL 을 정적 분석해 참조
 * 테이블(JOIN·서브쿼리 포함)을 모으고 semantic table 로 역매핑한다. Universe 전체를 보여주지 않는 이유는
 * 소스 하나에 semantic table 이 수천 개인 배포가 있어서다: 고를 것이 늘면 고르기가 더 어려워진다.
 *
 * <p>분석은 외부 홉이라 실패가 정상 범주다 — 그래서 이 클래스는 던지지 않고, 못 좁히면 후보를
 * 내지 않는다. 전체로 넓히면 보고서가 읽지 않는 테이블을 감시 대상으로 저장할 수 있게 되고, 그
 * 테이블의 워터마크가 이 보고서의 갱신 여부를 정한다. 후보가 없으면 예약한 시점마다 항상 갱신한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportWatermarkSuggester {

    /**
     * 후보 하나 — 화면 표시와 저장에 필요한 것만. {@code expression} 은 null 가능(=행 수만 본다).
     * {@code sourceId} 는 이 테이블을 읽는 dataset 이 도는 좌표이고, 어느 dataset 이 읽는지 못 가렸으면 null 이다.
     */
    public record Candidate(String qualifiedTable, String expression, String label, String note, Long sourceId) {}

    /**
     * 한 보고서에서 분석할 dataset 상한. 보고서 하나가 차트 수십 개를 들 수 있고 분석은 dataset
     * 마다 외부 홉이라, 화면이 열리기까지의 시간이 dataset 수에 비례해 늘어난다.
     */
    private static final int MAX_ANALYZED_DATASETS = 20;

    /** 앞에 있을수록 "마지막 변경 시각"에 가깝다 — 같은 테이블에 후보가 여럿일 때의 우선순위. */
    private static final List<String> TIME_COLUMN_HINTS =
            List.of("updated_at", "modified_at", "update_dt", "upd_dt", "created_at", "create_dt",
                    "reg_dt", "insert_dt", "load_dt", "etl_dt", "base_ym", "base_dt", "ym", "dt");

    private final ReportRefreshTargetResolver targetResolver;
    private final SavedSqlBindingService savedSqlBindingService;
    private final EvalCaseSqlAnalyzer sqlAnalyzer;
    private final SqlTableResolver sqlTableResolver;
    private final SlVersionQueryService slVersionQueryService;
    private final SemanticColumnRepository semanticColumnRepository;

    /**
     * 이 보고서가 읽는 테이블. 빈 목록이면 감시 대상을 고를 수 없다 — 읽는 테이블을 Semantic Layer
     * semantic table 로 옮기지 못했거나 Semantic Layer 가 이 Universe 를 모른다.
     */
    public List<Candidate> candidates(Report report) {
        Long versionId = versionIdOf(report.getUniverseId());
        if (versionId == null) return List.of();
        Map<String, DbSource> referenced = referencedTables(report, versionId);
        List<SemanticTable> models = resolveTables(versionId, referenced.keySet());
        if (models.isEmpty()) return List.of();
        DbSource firstSource = targetResolver.resolveAll(report).stream().findFirst().orElse(null);
        return toCandidates(models, qualifierIndex(referenced.keySet()), sourceIndex(referenced),
                firstSource, versionId);
    }

    /**
     * SQL 하나가 읽는 테이블 — Data Endpoint 의 예약 갱신이 감시 대상의 식을 그때마다 다시 끌어낸다. 못 좁히면 빈 목록이다.
     *
     * @param source 그 SQL 이 도는 좌표 — 후보의 {@code sourceId}
     */
    public List<Candidate> candidates(Long universeId, String sql, DbSource source) {
        Long versionId = versionIdOf(universeId);
        if (versionId == null || sql == null || sql.isBlank()) return List.of();
        Map<String, DbSource> referenced = new LinkedHashMap<>();
        try {
            for (String table : ExprReferences.from(sqlAnalyzer.analyze(versionId, sql)).tables()) {
                referenced.putIfAbsent(table, source);
            }
        } catch (Exception e) {
            log.warn("[auto-refresh] SQL 분석 실패 (universeId={}): {}", universeId, e.toString());
            return List.of();
        }
        List<SemanticTable> models = resolveTables(versionId, referenced.keySet());
        return toCandidates(models, qualifierIndex(referenced.keySet()), sourceIndex(referenced), source, versionId);
    }

    /**
     * 컬럼은 semantic table 단위로 한 번씩 부르지 않고 <b>한 번에</b> 읽는다 — 보고서 하나가 테이블 수십 개를
     * 읽을 수 있고, semantic table 마다 왕복하면 화면 한 번 여는 데 그만큼의 쿼리가 나간다.
     */
    private List<Candidate> toCandidates(List<SemanticTable> models, Map<String, String> asWritten,
                                         Map<String, DbSource> readAt, DbSource firstSource,
                                         Long versionId) {
        if (models.isEmpty()) return List.of();
        Map<Long, List<SemanticColumn>> columnsByTable = columnsOf(models, versionId);
        List<Candidate> out = new ArrayList<>();
        for (SemanticTable m : models) {
            String expr = deriveExpression(columnsByTable.getOrDefault(m.getTableId(), List.of()));
            DbSource source = lookup(readAt, m.getTableName(), m.getName());
            DbSource schemaSource = source != null ? source : firstSource;
            out.add(new Candidate(
                    qualify(m, asWritten, schemaSource == null ? null : schemaSource.getSchemaName()),
                    expr,
                    m.getName() != null ? m.getName() : m.getTableName(),
                    expr != null ? expr : "row count only",
                    source == null ? null : source.getId()));
        }
        return out;
    }

    private Map<Long, List<SemanticColumn>> columnsOf(List<SemanticTable> models, Long versionId) {
        List<Long> ids = new ArrayList<>();
        for (SemanticTable m : models) {
            if (m.getTableId() != null) ids.add(m.getTableId());
        }
        if (ids.isEmpty()) return Map.of();
        try {
            Map<Long, List<SemanticColumn>> bySemanticTable = new LinkedHashMap<>();
            for (SemanticColumn e : TableScopedQueries
                    .columns(semanticColumnRepository, versionId, ids)) {
                if (e.getVisibility() != ColumnVisibility.INCLUDED) continue;
                bySemanticTable.computeIfAbsent(e.getTableId(), k -> new ArrayList<>()).add(e);
            }
            return bySemanticTable;
        } catch (Exception e) {
            log.warn("[auto-refresh] 컬럼 일괄 조회 실패 — 워터마크 식 없이 진행: {}", e.toString());
            return Map.of();
        }
    }

    /**
     * 이 테이블의 "바뀌었나"를 가장 싸게 대표하는 식. 시각 컬럼이 있으면 {@code MAX(col)} 이고,
     * 없으면 null 이다 — 그 경우 probe 는 행 수만 본다.
     *
     * <p><b>없는 것을 지어내지 않는다</b>: 아무 숫자 컬럼이나 {@code MAX} 를 걸면 그게 단조 증가라는
     * 보장이 없어(코드값·금액) 변경 감지가 조용히 틀린다. 행 수만 보는 쪽이 덜 정확하되 안 틀린다.
     */
    public String deriveExpression(List<SemanticColumn> columns) {
        SemanticColumn best = null;
        int bestRank = Integer.MAX_VALUE;
        for (SemanticColumn c : columns) {
            if (!isTimeLike(c.getType())) continue;
            int rank = rankOf(columnNameOf(c));
            if (rank < bestRank) {
                bestRank = rank;
                best = c;
            }
        }
        return best == null ? null : "MAX(" + columnNameOf(best) + ")";
    }

    /**
     * 보고서가 읽는 테이블 — <b>SQL 에 적힌 그대로</b>(한정자 포함) → 그것을 읽는 dataset 이 도는 좌표(못 풀면
     * null). dataset 전부의 합집합이고, 여러 dataset 이 읽으면 좌표가 풀린 앞선 dataset 의 것이다.
     */
    private Map<String, DbSource> referencedTables(Report report, Long versionId) {
        Map<String, DbSource> tables = new LinkedHashMap<>();
        for (DatasetSql ds : reportSqls(report)) {
            try {
                for (String table : ExprReferences.from(sqlAnalyzer.analyze(versionId, ds.sql())).tables()) {
                    if (tables.get(table) == null) tables.put(table, ds.source());
                }
            } catch (Exception e) {
                // 분석은 외부 홉이다 — dataset 하나가 실패해도 나머지의 테이블은 살린다.
                log.warn("[auto-refresh] dataset SQL 분석 실패 (reportId={}): {}",
                        report.getReportId(), e.toString());
            }
        }
        return tables;
    }

    private List<SemanticTable> resolveTables(Long versionId, Set<String> tables) {
        if (tables.isEmpty()) return List.of();
        try {
            return sqlTableResolver.resolveTables(versionId, tables).tables();
        } catch (Exception e) {
            log.warn("[auto-refresh] 참조 테이블을 semantic table 로 못 옮겼다 (versionId={}): {}",
                    versionId, e.toString());
            return List.of();
        }
    }

    /**
     * 벗은 테이블명 → SQL 에 적혀 있던 한정 이름. semantic table 역매핑은 한정자를 떼고 매칭하므로 그대로
     * 두면 {@code css_daquv.T} 가 {@code T} 로 납작해지는데, 그 이름으로 만든 probe 는 dataset·
     * schema 를 요구하는 소스(BigQuery 등)에서 실행 자체가 거부된다.
     */
    private Map<String, String> qualifierIndex(Set<String> referenced) {
        Map<String, String> index = new LinkedHashMap<>();
        for (String raw : referenced) {
            String clean = unquote(raw);
            if (clean.isBlank()) continue;
            index.putIfAbsent(bareName(clean).toLowerCase(Locale.ROOT), clean);
        }
        return index;
    }

    /** 벗은 테이블명 → 그것을 읽는 dataset 이 도는 좌표. {@link #qualifierIndex} 와 같은 키다. */
    private Map<String, DbSource> sourceIndex(Map<String, DbSource> referenced) {
        Map<String, DbSource> index = new LinkedHashMap<>();
        for (Map.Entry<String, DbSource> e : referenced.entrySet()) {
            String clean = unquote(e.getKey());
            if (clean.isBlank() || e.getValue() == null) continue;
            index.putIfAbsent(bareName(clean).toLowerCase(Locale.ROOT), e.getValue());
        }
        return index;
    }

    private static String unquote(String s) {
        return s.replace("`", "").replace("\"", "").replace("[", "").replace("]", "").trim();
    }

    private static String bareName(String qualified) {
        int dot = qualified.lastIndexOf('.');
        return dot >= 0 ? qualified.substring(dot + 1) : qualified;
    }

    /**
     * 이 보고서가 실행하는 SQL 전부. dataset 마다 자기 bookmark(또는 인라인 SQL)를 들고, 그것이
     * {@code datasetsJson} 에 산다 — {@code report.bookmarkId} 는 그중 대표 하나일 뿐이라 그것만
     * 보면 차트 하나의 테이블만 얻는다.
     */
    private List<DatasetSql> reportSqls(Report report) {
        List<DatasetSql> out = new ArrayList<>();
        Set<Long> seenBookmarks = new LinkedHashSet<>();
        List<DatasetInfo> datasets = targetResolver.datasets(report);
        for (DatasetInfo ds : datasets) {
            if (out.size() >= MAX_ANALYZED_DATASETS) {
                log.info("[auto-refresh] dataset {}개까지만 분석한다 (reportId={})",
                        MAX_ANALYZED_DATASETS, report.getReportId());
                break;
            }
            if (ds.getBookmarkId() != null) {
                // 같은 bookmark 를 여러 dataset 이 공유하면 분석 왕복만 늘고 결과는 같다.
                if (!seenBookmarks.add(ds.getBookmarkId())) continue;
                String sql = boundSql(report, ds.getBookmarkId());
                if (sql != null && !sql.isBlank()) {
                    out.add(new DatasetSql(sql, targetResolver.resolve(report, ds).orElse(null)));
                }
            } else if (ds.getSqlQuery() != null && !ds.getSqlQuery().isBlank()) {
                out.add(new DatasetSql(ds.getSqlQuery(), targetResolver.resolve(report, ds).orElse(null)));
            }
        }
        if (datasets.isEmpty() && report.getBookmarkId() != null) {
            // datasetsJson 이 없는 옛 보고서 — 대표 bookmark 하나가 그 보고서의 전부다. dataset 이 있는데
            // SQL 이 하나도 안 모였을 때는 기대지 않는다: 대표는 N 개 중 하나라 그 하나의 테이블만 후보가 된다.
            String sql = boundSql(report, report.getBookmarkId());
            if (sql != null && !sql.isBlank()) {
                out.add(new DatasetSql(sql, targetResolver.resolveAll(report).stream().findFirst().orElse(null)));
            }
        }
        return out;
    }

    /** {@code source} 는 null 가능 — 그 dataset 의 좌표를 못 풀었다. */
    private record DatasetSql(String sql, DbSource source) {}

    private String boundSql(Report report, Long bookmarkId) {
        try {
            return savedSqlBindingService.resolveBoundSql(bookmarkId, report.getUserId());
        } catch (Exception e) {
            log.warn("[auto-refresh] bookmark SQL 을 못 읽었다 (reportId={}, bookmarkId={}): {}",
                    report.getReportId(), bookmarkId, e.toString());
            return null;
        }
    }

    private Long versionIdOf(Long universeId) {
        try {
            return slVersionQueryService.getMainVersion(universeId).getVersionId();
        } catch (Exception e) {
            log.warn("[auto-refresh] main version 해석 실패 (universeId={}): {}",
                    universeId, e.toString());
            return null;
        }
    }

    /**
     * probe SQL 의 {@code FROM} 에 그대로 들어가는 이름.
     *
     * <p><b>SQL 에 적혀 있던 한정 이름이 1순위다</b> — Semantic Table 의 schema 는 비어 있는 배포가
     * 흔한데(예: BigQuery), 그 경우 벗은 이름으로 probe 를 만들면
     * {@code Table "T" must be qualified with a dataset} 로 실행이 거부된다. 보고서 SQL 이 이미
     * 실행 가능한 이름을 들고 있으므로 그것을 그대로 쓴다.
     */
    private String qualify(SemanticTable model, Map<String, String> asWritten, String sourceSchema) {
        String table = model.getTableName();
        String written = lookup(asWritten, table, model.getName());
        // 분석기가 한정 이름을 돌려주는 방언에서는 그것이 가장 정확하다(실행되던 이름 그대로).
        if (written != null && written.indexOf('.') >= 0) return written;

        String schema = model.getSchemaName();
        if (schema != null && !schema.isBlank()) return schema + "." + table;
        // Semantic Table 에 schema 가 비어 있는 배포가 흔하고,
        // 분석기도 dataset 한정자를 떼고 돌려준다. 그때 실행 가능한 이름을 아는 곳은 실행 좌표뿐이다 —
        // 벗은 이름으로 probe 를 만들면 BigQuery 가 "must be qualified with a dataset" 으로 거부한다.
        if (sourceSchema != null && !sourceSchema.isBlank()
                && table != null && table.indexOf('.') < 0) {
            return sourceSchema + "." + table;
        }
        return written != null ? written : table;
    }

    private static <T> T lookup(Map<String, T> byBareName, String table, String name) {
        if (table != null && !table.isBlank()) {
            T hit = byBareName.get(table.toLowerCase(Locale.ROOT));
            if (hit != null) return hit;
        }
        if (name != null && !name.isBlank()) {
            return byBareName.get(name.toLowerCase(Locale.ROOT));
        }
        return null;
    }

    private String columnNameOf(SemanticColumn element) {
        String physical = element.getColumn();
        return (physical == null || physical.isBlank()) ? element.getName() : physical;
    }

    private boolean isTimeLike(String type) {
        if (type == null) return false;
        String t = type.toLowerCase(Locale.ROOT);
        return t.contains("date") || t.contains("time");
    }

    private int rankOf(String columnName) {
        if (columnName == null) return Integer.MAX_VALUE - 1;
        String lower = columnName.toLowerCase(Locale.ROOT);
        for (int i = 0; i < TIME_COLUMN_HINTS.size(); i++) {
            if (lower.equals(TIME_COLUMN_HINTS.get(i))) return i;
        }
        for (int i = 0; i < TIME_COLUMN_HINTS.size(); i++) {
            if (lower.contains(TIME_COLUMN_HINTS.get(i))) return TIME_COLUMN_HINTS.size() + i;
        }
        // 시각 타입이긴 하나 이름으로는 못 고른 컬럼 — 후보는 되되 이름 맞은 것들 뒤에 선다.
        return Integer.MAX_VALUE - 1;
    }
}
