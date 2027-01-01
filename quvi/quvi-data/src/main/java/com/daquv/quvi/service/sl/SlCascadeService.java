package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeEvalCaseCascadeService;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.expr.ExpressionCallGraph;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.expr.SlExprReferenceBatch;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.ReferencesInputs;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.ReferenceGraphDto;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticIdentityHelper.TableIndex;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.util.Async;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Semantic Layer 카탈로그 cascade helper.
 *
 * <p>Join 과 Expression 의 `expr` 는 모두 raw SQL fragment 다. expr 안의 semantic table/column 참조는
 * SQL 분석({@link JoinExprAnalyzer}, {@link ExpressionExprAnalyzer})으로 추출해
 * 카탈로그 매칭한다.
 *
 * <p>expression 본문은 다른 expression 을 {@code EXPRESSION('name')} 으로 부를 수 있다 — 호출은 의존이라, 어떤
 * expression 이 cascade 로 사라지면 그것을 (거슬러) 부르는 expression 도 함께 사라진다({@link ExpressionCallGraph}).
 * 남기면 부르는 쪽이 이름이 없어 실행마다 거부되는 조각으로 프롬프트에 남는다.
 *
 * <p>⛔ <b>여기의 어떤 cascade 도 EvalCase 를 건드리지 않는다</b> — Eval Case 는 version 을 비교하는 자라
 * Semantic Layer 를 따라 움직이지 않는다(merge 때도 지우지 않는다 — {@link SlMergeEvalCaseCascadeService} 는 영향만
 * 산출한다). 아래 산출 메서드들이 EvalCase 참조를 <b>계산은</b> 하되(reference count·영향 표시용) cascade 대상으로는
 * 넣지 않는 것이 그래서다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlCascadeService {

    private final SemanticTableRepository tableRepository;
    private final CustomContextCitations customContextCitations;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final JoinExprAnalyzer joinExprAnalyzer;
    private final ExpressionExprAnalyzer expressionExprAnalyzer;
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    private final SqlIdentifierRewriter sqlIdentifierRewriter;
    private final SlAnalyzerContext slAnalyzerContext;
    private final SemanticAccessRuleRepository accessRuleRepository;

    // 편집 뒤 Eval Case 도달 계산이 편집마다 version 의 Gold SQL 전부를 다시 분석하지 않게 호출 사이에 둔다. references 는
    // 문장·방언·Semantic Table 이름에만 달려 있어 Semantic Column·Join·Expression 편집 사이에 그대로다.
    private final GoldSqlReferenceMemo goldSqlReferences = new GoldSqlReferenceMemo();

    /** 이 version 의 expression 호출 그래프 — 본문마다 그것이 읽는 소스의 방언으로 읽는다. */
    public ExpressionCallGraph callGraph(Long versionId, List<SemanticExpression> expressions) {
        // 아무도 부르지 않으면 방언을 찾지 않는다 — 찾는 일이 version → Universe → 연결을 읽는다.
        if (expressions.stream().noneMatch(e -> ExpressionCallGraph.mayCall(e.getExpr()))) {
            return ExpressionCallGraph.of(expressions, (Dialect) null);
        }
        ExprDialect dialects = ExprDialect.of(slAnalyzerContext, versionId);
        return ExpressionCallGraph.of(expressions, dialectOfExpression(dialects, mixedClient(versionId, dialects)));
    }

    private Function<String, Dialect> dialectOfExpression(ExprDialect dialects, SqlAnalysisService client) {
        return body -> dialects.ofExpression(expressionExprAnalyzer, body, client);
    }

    // 방언을 고를 때만 분석한다 — 방언이 하나면 client 를 만들지 않는다(만드는 일이 manifest 를 읽는다).
    private SqlAnalysisService mixedClient(Long versionId, ExprDialect dialects) {
        return dialects.mixed() ? evalCaseSqlAnalyzer.createShared(versionId) : null;
    }

    /**
     * expression 이름이 바뀌면 그것을 부르는 본문의 {@code EXPRESSION('old')} 도 새 이름으로 고친다.
     *
     * @return 고친 expression 의 이름
     */
    List<String> renameExpressionCalls(Long versionId, String oldName, String newName) {
        List<SemanticExpression> all = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        if (all.stream().noneMatch(e -> ExpressionCallGraph.mayCall(e.getExpr()))) return List.of();
        ExprDialect dialects = ExprDialect.of(slAnalyzerContext, versionId);
        Function<String, Dialect> dialectOf = dialectOfExpression(dialects, mixedClient(versionId, dialects));
        List<String> renamed = new ArrayList<>();
        for (ExpressionCallGraph.RenamedCall call : ExpressionCallGraph.of(all, dialectOf)
                .callersAfterRename(oldName, newName, dialectOf)) {
            SemanticExpression caller = call.caller();
            caller.update(null, call.expr());
            expressionRepository.save(caller);
            renamed.add(caller.getName());
        }
        return renamed;
    }

    /**
     * versionId 안의 모든 join 을 한 번씩 analyze_sql 로 분석한 references 캐시.
     * deleteTable/deleteColumn/computeReferenceGraph 에서 N+1 호출을 피하기 위해 한 번 빌드 후 재사용.
     */
    JoinReferenceCache buildJoinReferenceCache(Long versionId, List<SemanticJoin> joins) {
        return buildJoinReferenceCache(joins, sharedAnalyzeClient(versionId, joins),
                ExprDialect.of(slAnalyzerContext, versionId));
    }

    /**
     * {@code client} 를 전량에 재사용하는 변형 ({@link #sharedAnalyzeClient}). null 이면 건별 생성. 조각마다 그것이 읽는
     * 소스의 방언으로 읽고 그 방언을 캐시에 함께 둔다 — 이름을 고쳐 쓸 때 같은 방언으로 읽어야 한다.
     */
    JoinReferenceCache buildJoinReferenceCache(List<SemanticJoin> joins, SqlAnalysisService client,
                                               ExprDialect dialects) {
        Map<Long, ExprReferences> map = new HashMap<>();
        Map<Long, String> readIn = new HashMap<>();
        Set<Long> unanalyzed = new HashSet<>();
        for (SemanticJoin join : joins) {
            try {
                ExprDialect.Read read = dialects.join(joinExprAnalyzer, join.getExpr(), client);
                if (unread(read.result())) {
                    log.warn("[buildJoinReferenceCache] unreadable — joinId={}, expr={}",
                            join.getJoinId(), join.getExpr());
                    map.put(join.getJoinId(), ExprReferences.empty());
                    unanalyzed.add(join.getJoinId());
                    continue;
                }
                map.put(join.getJoinId(), ExprReferences.from(read.result()));
                readIn.put(join.getJoinId(), read.dialect());
            } catch (BusinessException e) {
                log.warn("[buildJoinReferenceCache] analyze failed — joinId={}, expr={}, msg={}",
                        join.getJoinId(), join.getExpr(), e.getMessage(), e);
                map.put(join.getJoinId(), ExprReferences.empty());
                unanalyzed.add(join.getJoinId());
            }
        }
        return new JoinReferenceCache(map, unanalyzed, readIn);
    }

    /**
     * versionId 안의 모든 expression 을 한 번씩 analyze_sql 로 분석한 references 캐시.
     * 동일 패턴 — N+M 호출 회피용 한 번 빌드 후 재사용.
     */
    ExpressionReferenceCache buildExpressionReferenceCache(Long versionId, List<SemanticExpression> expressions) {
        return buildExpressionReferenceCache(expressions, sharedAnalyzeClient(versionId, expressions),
                ExprDialect.of(slAnalyzerContext, versionId));
    }

    /** {@link #buildJoinReferenceCache(List, SqlAnalysisService, ExprDialect)} 의 expression 판. */
    ExpressionReferenceCache buildExpressionReferenceCache(List<SemanticExpression> expressions,
                                                           SqlAnalysisService client, ExprDialect dialects) {
        Map<Long, ExprReferences> map = new HashMap<>();
        Map<Long, String> readIn = new HashMap<>();
        Set<Long> unanalyzed = new HashSet<>();
        for (SemanticExpression expression : expressions) {
            try {
                ExprDialect.Read read = dialects.expression(expressionExprAnalyzer, expression.getExpr(), client);
                if (unread(read.result())) {
                    log.warn("[buildExpressionReferenceCache] unreadable — expressionId={}, expr={}",
                            expression.getExpressionId(), expression.getExpr());
                    map.put(expression.getExpressionId(), ExprReferences.empty());
                    unanalyzed.add(expression.getExpressionId());
                    continue;
                }
                map.put(expression.getExpressionId(), ExprReferences.from(read.result()));
                readIn.put(expression.getExpressionId(), read.dialect());
            } catch (BusinessException e) {
                log.warn("[buildExpressionReferenceCache] analyze failed — expressionId={}, expr={}, msg={}",
                        expression.getExpressionId(), expression.getExpr(), e.getMessage(), e);
                map.put(expression.getExpressionId(), ExprReferences.empty());
                unanalyzed.add(expression.getExpressionId());
            }
        }
        return new ExpressionReferenceCache(map, unanalyzed, readIn);
    }

    boolean joinReferencesTable(SemanticJoin join, JoinReferenceCache cache, SemanticTable semanticTable,
                                TableIndex semanticTables) {
        ExprReferences refs = cache.get(join.getJoinId());
        return refs != null && containsTable(refs, semanticTable, semanticTables);
    }

    boolean joinReferencesColumn(SemanticJoin join, JoinReferenceCache cache,
                                  SemanticTable semanticTable, SemanticColumn semanticColumn, TableIndex semanticTables,
                                  ColumnLookupIndex semanticColumns) {
        ExprReferences refs = cache.get(join.getJoinId());
        return refs != null && containsColumn(refs, semanticTable, semanticColumn, semanticTables, semanticColumns);
    }

    boolean expressionReferencesTable(SemanticExpression expression, ExpressionReferenceCache cache,
                                      SemanticTable semanticTable, TableIndex semanticTables) {
        ExprReferences refs = cache.get(expression.getExpressionId());
        return refs != null && containsTable(refs, semanticTable, semanticTables);
    }

    boolean expressionReferencesColumn(SemanticExpression expression, ExpressionReferenceCache cache,
                                        SemanticTable semanticTable, SemanticColumn semanticColumn, TableIndex semanticTables,
                                        ColumnLookupIndex semanticColumns) {
        ExprReferences refs = cache.get(expression.getExpressionId());
        return refs != null && containsColumn(refs, semanticTable, semanticColumn, semanticTables, semanticColumns);
    }

    /**
     * 문장 속 이름을 semantic table 하나로 귀속하는 색인 — version 의 semantic table 전부에 {@code mustInclude} 를 더한다.
     *
     * <p>계약: 대상 semantic table 을 지우거나 이름을 바꾸기 <b>전</b>에 부를 것. 바뀐 뒤의 목록으로 만들면 옛 이름이
     * 아무 semantic table 로도 풀리지 않는다.
     */
    TableIndex tableIndex(Long versionId, Collection<SemanticTable> mustInclude) {
        List<SemanticTable> semanticTables = new ArrayList<>(tableRepository.findByVersionIdOrderByNameAsc(versionId));
        for (SemanticTable m : mustInclude) {
            if (m == null) continue;
            boolean present = semanticTables.stream().anyMatch(x -> x == m
                    || (m.getTableId() != null && m.getTableId().equals(x.getTableId())));
            if (!present) semanticTables.add(m);
        }
        return SemanticIdentityHelper.tableIndex(semanticTables);
    }

    /**
     * 한정자 없는 컬럼을 semantic table 에 귀속할 카탈로그 — version 의 semantic column 전부에 {@code mustInclude} 를 더한다.
     *
     * <p>계약: {@link #tableIndex} 와 같다 — 대상을 지우거나 이름을 바꾸기 <b>전</b>에 부를 것.
     */
    ColumnLookupIndex columnIndex(Long versionId, TableIndex semanticTables, Collection<SemanticColumn> mustInclude) {
        List<SemanticColumn> semanticColumns = new ArrayList<>(columnRepository.findByVersionIdOrderByNameAsc(versionId));
        for (SemanticColumn m : mustInclude) {
            if (m == null) continue;
            boolean present = semanticColumns.stream().anyMatch(x -> x == m
                    || (m.getColumnId() != null && m.getColumnId().equals(x.getColumnId())));
            if (!present) semanticColumns.add(m);
        }
        return ColumnLookupIndex.build(semanticColumns, semanticTables);
    }

    /**
     * versionId 의 LayerVersion → Universe 의 기본 소스로 모든 EvalCase 의 goldSql 을 한 번씩
     * analyze_sql 로 분석한 references 캐시. semantic column/semantic table 삭제 cascade 와 reference count
     * 양쪽에서 재사용.
     */
    public EvalCaseReferenceCache buildEvalCaseReferenceCache(Long versionId, List<EvalCase> tests) {
        return buildEvalCaseReferenceCache(versionId, tests, sharedAnalyzeClient(versionId, tests));
    }

    /** {@code client} 를 전량에 재사용하는 변형 ({@link #sharedAnalyzeClient}). null 이면 건별 생성. */
    public EvalCaseReferenceCache buildEvalCaseReferenceCache(Long versionId, List<EvalCase> tests,
                                                     SqlAnalysisService client) {
        Map<Integer, ExprReferences> map = new HashMap<>();
        Set<Integer> unanalyzed = new HashSet<>();
        if (tests.isEmpty()) return new EvalCaseReferenceCache(map);

        List<String> evalCaseIds = tests.stream().map(t -> String.valueOf(t.getId())).toList();
        Map<String, String> goldSqlByEvalCaseId = textStoreService.readBatch(TextStoreEntityType.EVAL_CASE, evalCaseIds, "goldSql");
        ReferencesInputs inputs = referencesInputs(client);

        for (EvalCase test : tests) {
            String goldSql = goldSqlByEvalCaseId.get(String.valueOf(test.getId()));
            if (goldSql == null || goldSql.isBlank()) {
                map.put(test.getId(), ExprReferences.empty());
                continue;
            }
            ExprReferences known = inputs != null ? goldSqlReferences.get(inputs, goldSql) : null;
            if (known != null) {
                map.put(test.getId(), known);
                continue;
            }
            try {
                AnalyzeSqlResult result = evalCaseSqlAnalyzer.analyzeWith(versionId, goldSql, client);
                if (unread(result)) {
                    log.warn("[buildEvalCaseReferenceCache] unreadable gold SQL — evalCaseId={}", test.getId());
                    map.put(test.getId(), ExprReferences.empty());
                    unanalyzed.add(test.getId());
                    continue;
                }
                ExprReferences refs = ExprReferences.from(result);
                map.put(test.getId(), inputs != null ? goldSqlReferences.put(inputs, goldSql, refs) : refs);
            } catch (BusinessException e) {
                log.warn("[buildEvalCaseReferenceCache] analyze failed — evalCaseId={}, msg={}",
                        test.getId(), e.getMessage());
                map.put(test.getId(), ExprReferences.empty());
                unanalyzed.add(test.getId());
            }
        }
        return new EvalCaseReferenceCache(map, unanalyzed);
    }

    /** 저장된 Eval Case 가 아닌 Gold SQL 들의 references. 읽지 못한 문장은 결과에 없다 — 참조가 없는 것과 다르다. */
    public Map<String, ExprReferences> goldSqlReferences(Long versionId, Collection<String> goldSqls) {
        Map<String, ExprReferences> bySql = new HashMap<>();
        SqlAnalysisService client = sharedAnalyzeClient(versionId, goldSqls);
        ReferencesInputs inputs = referencesInputs(client);
        for (String goldSql : goldSqls) {
            ExprReferences known = inputs != null ? goldSqlReferences.get(inputs, goldSql) : null;
            if (known != null) {
                bySql.put(goldSql, known);
                continue;
            }
            try {
                AnalyzeSqlResult result = evalCaseSqlAnalyzer.analyzeWith(versionId, goldSql, client);
                if (unread(result)) continue;
                ExprReferences refs = ExprReferences.from(result);
                bySql.put(goldSql, inputs != null ? goldSqlReferences.put(inputs, goldSql, refs) : refs);
            } catch (BusinessException e) {
                log.warn("[goldSqlReferences] analyze failed — msg={}", e.getMessage());
            }
        }
        return bySql;
    }

    // 파싱되지 않는 SQL 은 예외가 아니라 invalid 결과로 온다 — 그대로 references 로 바꾸면 "참조 없음" 과 섞인다.
    private static boolean unread(AnalyzeSqlResult result) {
        return result == null || !result.isValid();
    }

    // 읽지 못하면(manifest 적재 실패) 담아 두지 않고 건마다 분석한다 — 분석도 같은 이유로 실패해 그 경고가 건마다 남는다.
    private static ReferencesInputs referencesInputs(SqlAnalysisService client) {
        if (client == null) return null;
        try {
            return client.referencesInputs();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * batch 분석용 shared client.
     *
     * <p><b>함정</b>: client 를 건별로 새로 만들면 그때마다 새 {@code SemanticLayerLoader} 가 붙고,
     * loader 의 manifest 캐시는 인스턴스 필드라 1 회용 인스턴스에서는 절대 히트하지 않는다 —
     * manifest DB 로드가 분석 건수만큼 반복된다. 그래서 캐시 빌더들은 client 하나를 공유한다.
     *
     * <p>분석할 항목이 없으면 만들지 않는다 (client 생성이 dialect 해소 = versionId 의 universe
     * 기본 소스 조회를 건다).
     */
    private SqlAnalysisService sharedAnalyzeClient(Long versionId, Collection<?> items) {
        if (items == null || items.isEmpty()) return null;
        return evalCaseSqlAnalyzer.createShared(versionId);
    }

    // 물리명이 여러 semantic table 에 걸리면 어느 semantic table 의 참조로도 세지 않는다(TableIndex) — 그 문장이 어느 테이블을
    // 딛는지 모르는 채 걷으면 남의 테이블에 딸린 expression·join 까지 지운다.
    private boolean containsTable(ExprReferences refs, SemanticTable semanticTable, TableIndex semanticTables) {
        for (String table : refs.tables()) {
            if (semanticTables.refersTo(table, semanticTable)) return true;
        }
        // 조각은 바깥 테이블을 FROM 없이 `TABLE.col` 로 가리킨다 — 그 한정자는 columns 에만 남고
        // tables 에 오르지 않는다. tables 만 보면 rename 이 이런 조각을 빼고 옛 이름을 남긴다.
        for (ColumnRef ref : refs.columns()) {
            if (semanticTables.refersTo(ref.table(), semanticTable)) return true;
        }
        return false;
    }

    private boolean containsColumn(ExprReferences refs, SemanticTable semanticTable, SemanticColumn semanticColumn,
                                    TableIndex semanticTables, ColumnLookupIndex semanticColumns) {
        if (semanticTable == null) return false;
        for (ColumnRef ref : refs.columns()) {
            boolean ofTable = ref.table() == null
                    ? semanticColumns.soleOwner(ref.column(), semanticTable)
                    : semanticTables.refersTo(ref.table(), semanticTable);
            if (!ofTable) continue;
            if (semanticColumns.resolveIn(semanticTable.getTableId(), ref.column()).stream()
                    .anyMatch(el -> sameColumn(el, semanticColumn))) return true;
        }
        return false;
    }

    private static boolean sameColumn(SemanticColumn a, SemanticColumn b) {
        return a == b || (a.getColumnId() != null && a.getColumnId().equals(b.getColumnId()));
    }

    // 한정자 없는 컬럼은 분석이 소속을 비워 둔다 — 그 이름을 가진 semantic table 이 하나뿐이면 그 semantic table 의 참조로 센다
    // (soleOwner). 둘 이상이 나눠 가진 이름은 어느 쪽 것인지 모르니 cascade 가 지우지 않고, 대상 semantic table 이 그중
    // 하나면 preview 에 보인다. 세지 않고 넘기면 숨기거나 지운 컬럼의 이름을 든 본문이 아무 말 없이 프롬프트에 남는다.
    private static boolean namesBareColumnOf(ExprReferences refs, SemanticTable semanticTable,
                                             ColumnLookupIndex semanticColumns) {
        if (refs == null) return false;
        for (ColumnRef ref : refs.columns()) {
            if (ref.table() == null && semanticColumns.soleOwner(ref.column(), semanticTable)) return true;
        }
        return false;
    }

    /** {@code targets} 가 null 이면 대상 semantic table 의 어느 컬럼이든 본다. */
    private static boolean namesSharedBareColumn(ExprReferences refs, SemanticTable semanticTable,
                                                 List<SemanticColumn> targets, ColumnLookupIndex semanticColumns) {
        if (refs == null) return false;
        for (ColumnRef ref : refs.columns()) {
            if (ref.table() != null || !semanticColumns.sharedOwner(ref.column(), semanticTable)) continue;
            if (targets == null || semanticColumns.resolveIn(semanticTable.getTableId(), ref.column()).stream()
                    .anyMatch(el -> targets.stream().anyMatch(t -> sameColumn(el, t)))) return true;
        }
        return false;
    }

    CascadeDeletePreviewDto buildPreview(List<SemanticExpression> expressions,
                                           List<SemanticJoin> joins) {
        return buildPreview(expressions, joins, CitingDescriptions.none());
    }

    CascadeDeletePreviewDto buildPreview(InactiveCascadeImpact impact) {
        CascadeDeletePreviewDto preview =
                buildPreview(impact.dependentExpressions(), impact.dependentJoins(), impact.citingDescriptions());
        preview.setAccessRules(describeAccessRules(impact.accessRules()));
        preview.setUnanalyzed(describeUnanalyzed(impact.unanalyzed()));
        return preview;
    }

    CascadeDeletePreviewDto buildPreview(RenameCascadeImpact impact) {
        CascadeDeletePreviewDto preview =
                buildPreview(impact.dependentExpressions(), impact.dependentJoins(), impact.citingDescriptions());
        preview.setUnanalyzed(describeUnanalyzed(impact.unanalyzed()));
        return preview;
    }

    /**
     * rename 과 질의 표면에서 내리기가 한 update 에 같이 오면 두 영향을 합쳐 보인다 — 확인 뒤 status cascade 가 지우는 것
     * (이름으로 부르는 식까지)이 rename 의 영향에 가려 미리보기에서 빠지면 안 된다.
     */
    CascadeDeletePreviewDto buildPreview(RenameCascadeImpact rename, InactiveCascadeImpact inactive) {
        CascadeDeletePreviewDto renamed = buildPreview(rename);
        CascadeDeletePreviewDto removed = buildPreview(inactive);
        return CascadeDeletePreviewDto.builder()
                .hasDependencies(true)
                .expressions(union(renamed.getExpressions(), removed.getExpressions()))
                .joins(union(renamed.getJoins(), removed.getJoins()))
                .descriptions(except(removed.getDescriptions(), renamed.getDescriptions()))
                .rewrittenDescriptions(renamed.getDescriptions())
                .accessRules(removed.getAccessRules())
                .unanalyzed(union(renamed.getUnanalyzed(), removed.getUnanalyzed()))
                .build();
    }

    private static List<CascadeDeletePreviewDto.DependentEntity> except(List<CascadeDeletePreviewDto.DependentEntity> a,
                                                                        List<CascadeDeletePreviewDto.DependentEntity> b) {
        Set<String> drop = new HashSet<>();
        b.forEach(e -> drop.add(e.getKind() + ":" + e.getId()));
        return a.stream().filter(e -> !drop.contains(e.getKind() + ":" + e.getId())).toList();
    }

    private static List<CascadeDeletePreviewDto.DependentEntity> union(List<CascadeDeletePreviewDto.DependentEntity> a,
                                                                       List<CascadeDeletePreviewDto.DependentEntity> b) {
        Map<String, CascadeDeletePreviewDto.DependentEntity> out = new LinkedHashMap<>();
        for (List<CascadeDeletePreviewDto.DependentEntity> side : List.of(a, b)) {
            side.forEach(e -> out.putIfAbsent(e.getKind() + ":" + e.getId(), e));
        }
        return new ArrayList<>(out.values());
    }

    CascadeDeletePreviewDto buildPreview(List<SemanticExpression> expressions,
                                           List<SemanticJoin> joins,
                                           CitingDescriptions citing) {
        return CascadeDeletePreviewDto.builder()
                .hasDependencies(true)
                .expressions(expressions.stream()
                        .map(m -> CascadeDeletePreviewDto.DependentEntity.builder()
                                .id(m.getExpressionId())
                                .name(m.getName())
                                .description(ExprComments.text(m.getExpr()))
                                .build())
                        .toList())
                .joins(joins.stream()
                        .map(j -> CascadeDeletePreviewDto.DependentEntity.builder()
                                .id(j.getJoinId())
                                .name(j.getName())
                                .description(ExprComments.text(j.getExpr()))
                                .build())
                        .toList())
                .descriptions(describeCiting(citing))
                .accessRules(List.of())
                .unanalyzed(List.of())
                .build();
    }

    private static List<CascadeDeletePreviewDto.DependentEntity> describeUnanalyzed(Unanalyzed unanalyzed) {
        List<CascadeDeletePreviewDto.DependentEntity> out = new ArrayList<>();
        for (SemanticExpression e : unanalyzed.expressions()) {
            out.add(describedBy("EXPRESSION", e.getExpressionId(), e.getName(), ExprComments.text(e.getExpr())));
        }
        for (SemanticJoin j : unanalyzed.joins()) {
            out.add(describedBy("JOIN", j.getJoinId(), j.getName(), ExprComments.text(j.getExpr())));
        }
        return out;
    }

    private static List<CascadeDeletePreviewDto.AffectedAccessRule> describeAccessRules(List<SemanticAccessRule> rules) {
        return rules.stream()
                .map(r -> CascadeDeletePreviewDto.AffectedAccessRule.builder()
                        .id(r.getAccessRuleId())
                        .type(r.getRuleType().name().toLowerCase(Locale.ROOT))
                        .enforcement(r.getEnforcement().token())
                        .expression(r.getExpression())
                        .description(r.getDescription())
                        .build())
                .toList();
    }

    // ========== Access Rules using a column ==========

    private static final Pattern RULE_PLACEHOLDER = Pattern.compile("\\{\\{[^}]*\\}\\}");
    private static final Pattern RULE_STRING_LITERAL = Pattern.compile("'(?:[^']|'')*'");
    private static final Pattern RULE_IDENTIFIER =
            Pattern.compile("\"((?:[^\"]|\"\")*)\"|`([^`]*)`|\\[([^\\]]*)\\]|([\\p{L}_][\\p{L}\\p{N}_$#]*)");

    /**
     * 그 semantic table 의 Access Rule 가운데 본문이 대상 열 하나라도 부르는 것 — 행 제한(조건)과 열 제한(열 목록)만 열을
     * 쓴다. 지우거나 고치지 않는다: 그 열이 질의 표면에서 내려간 뒤 규칙은 고칠 때까지 결함이다(mandatory·열 제한은
     * 그 table 의 질의를 거부하고, best_effort 는 건너뛰인다). 그래서 운영자가 내리기 전에 보고 확인해야 한다.
     */
    List<SemanticAccessRule> accessRulesUsing(Long versionId, SemanticTable table, List<SemanticColumn> columns) {
        if (table == null || columns == null || columns.isEmpty()) return List.of();
        Set<String> names = new HashSet<>();
        for (SemanticColumn c : columns) {
            if (c.getName() != null) names.add(c.getName().toLowerCase(Locale.ROOT));
            if (c.getColumn() != null) names.add(c.getColumn().toLowerCase(Locale.ROOT));
        }
        return accessRuleRepository.findByVersionIdAndTableIdOrderByAccessRuleIdAsc(versionId, table.getTableId())
                .stream()
                .filter(r -> r.getRuleType() == AccessRuleType.WHERE || r.getRuleType() == AccessRuleType.COLUMN)
                .filter(r -> ruleNamesAny(r.getExpression(), names))
                .toList();
    }

    // 방언을 모르는 자리라 파서 대신 낱말로 맞춘다 — 문자열 리터럴과 {{변수}} 를 걷고 남은 식별자(따옴표 식별자 포함)를
    // 견준다. 틀려도 경고가 하나 더 뜰 뿐 아무것도 지우지 않으므로, 덜 잡는 쪽보다 더 잡는 쪽을 택한다.
    static boolean ruleNamesAny(String expression, Set<String> lowerNames) {
        if (expression == null || expression.isBlank() || lowerNames.isEmpty()) return false;
        String text = RULE_STRING_LITERAL.matcher(RULE_PLACEHOLDER.matcher(expression).replaceAll(" ")).replaceAll(" ");
        Matcher m = RULE_IDENTIFIER.matcher(text);
        while (m.find()) {
            String token = m.group(1) != null ? m.group(1).replace("\"\"", "\"")
                    : m.group(2) != null ? m.group(2)
                    : m.group(3) != null ? m.group(3)
                    : m.group(4);
            if (token != null && lowerNames.contains(token.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private List<CascadeDeletePreviewDto.DependentEntity> describeCiting(CitingDescriptions citing) {
        List<CascadeDeletePreviewDto.DependentEntity> out = new ArrayList<>();
        if (citing == null) return out;
        for (SemanticTable m : citing.semanticTables()) {
            out.add(describedBy("TABLE", m.getTableId(), SemanticIdentityHelper.forTable(m), m.getDescription()));
        }
        Map<Long, String> semanticTableNames = new HashMap<>();
        for (SemanticColumn e : citing.semanticColumns()) {
            String semanticTableName = semanticTableNames.computeIfAbsent(e.getTableId(), id -> tableRepository
                    .findById(new SemanticTable.PK(id, e.getVersionId()))
                    .map(SemanticIdentityHelper::forTable)
                    .orElse(String.valueOf(id)));
            out.add(describedBy("COLUMN", e.getColumnId(),
                    semanticTableName + "." + SemanticIdentityHelper.forColumn(e), e.getDescription()));
        }
        for (SemanticExpression e : citing.expressions()) {
            out.add(describedBy("EXPRESSION", e.getExpressionId(), e.getName(), ExprComments.text(e.getExpr())));
        }
        for (SemanticJoin j : citing.joins()) {
            out.add(describedBy("JOIN", j.getJoinId(), j.getName(), ExprComments.text(j.getExpr())));
        }
        for (CustomContextCitations.Item c : citing.contexts()) {
            out.add(describedBy(c.kind().name(), c.id(), c.title(), c.body()));
        }
        return out;
    }

    private static CascadeDeletePreviewDto.DependentEntity describedBy(String kind, Long id, String name,
                                                                       String description) {
        return CascadeDeletePreviewDto.DependentEntity.builder()
                .kind(kind).id(id).name(name).description(description).build();
    }

    // ========== Reference graph ==========

    /**
     * <p>semantic column 의 exprCount = 그 semantic column 의 column 을 참조하는 (joins + expressions) 개수.
     * semantic column 의 testCount = 그 semantic column 의 column 을 참조하는 EvalCase.goldSql 개수.
     * semantic table 식별자로 cross-check 하므로 동명 column 이 다른 semantic table 에 있어도 그 semantic table 안 semantic column 만 카운트.
     * expressions·joins 는 같은 분석 결과를 semantic column 쪽으로 뒤집기 전의 모양이다 — 둘이 한 번의 분석에서 나와야
     * 화면의 수와 목록이 어긋나지 않는다.
     */
    ReferenceGraphDto computeReferenceGraph(Long versionId) {
        List<SemanticTable> semanticTables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        List<Long> tableIds = semanticTables.stream().map(SemanticTable::getTableId).toList();
        List<SemanticColumn> allColumns = tableIds.isEmpty()
                ? List.of()
                : TableScopedQueries.columns(columnRepository, versionId, tableIds);
        List<SemanticExpression> allExpressions = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        List<SemanticJoin> allJoins = joinRepository.findByVersionIdOrderByNameAsc(versionId);
        List<EvalCase> allTests = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);

        // 세 캐시가 client 하나를 공유한다 — sharedAnalyzeClient 참고. 여기가 manifest 로드를
        // 분석 건수만큼 반복하던 자리다.
        SqlAnalysisService sharedClient =
                allJoins.isEmpty() && allExpressions.isEmpty() && allTests.isEmpty()
                        ? null
                        : evalCaseSqlAnalyzer.createShared(versionId);
        warmManifest(sharedClient);
        ExprDialect dialects = ExprDialect.of(slAnalyzerContext, versionId);
        // 분석은 bounded 병렬이다 — 이 경로는 트랜잭션 밖이라 worker 로 넘겨도 읽는 것이 같다. cascade 의 빌더는
        // 쓰기 트랜잭션 안에서 돌므로 직렬로 둔다(worker 는 그 트랜잭션의 변경을 보지 못한다).
        JoinReferenceCache joinCache = new JoinReferenceCache(analyzeInParallel(allJoins, SemanticJoin::getJoinId,
                j -> dialects.join(joinExprAnalyzer, j.getExpr(), sharedClient).result(), "referenceGraph.join"));
        ExpressionReferenceCache expressionCache = new ExpressionReferenceCache(analyzeInParallel(allExpressions,
                SemanticExpression::getExpressionId,
                e -> dialects.expression(expressionExprAnalyzer, e.getExpr(), sharedClient).result(),
                "referenceGraph.expression"));
        Map<String, String> goldSqlByEvalCaseId = allTests.isEmpty() ? Map.of() : textStoreService.readBatch(
                TextStoreEntityType.EVAL_CASE, allTests.stream().map(t -> String.valueOf(t.getId())).toList(), "goldSql");
        EvalCaseReferenceCache testCache = new EvalCaseReferenceCache(analyzeInParallel(allTests, EvalCase::getId, t -> {
            String goldSql = goldSqlByEvalCaseId.get(String.valueOf(t.getId()));
            return goldSql == null || goldSql.isBlank() ? null : evalCaseSqlAnalyzer.analyzeWith(versionId, goldSql, sharedClient);
        }, "referenceGraph.test"));
        // 캐시를 한 번만 훑어 semantic column 쪽으로 뒤집는다. semantic column 마다 전체 캐시를 재주사하면
        // O(E×(J+X+T)) 이고, containsColumn 가 그때마다 columns() 를 선형 스캔한다.
        ColumnLookupIndex index = ColumnLookupIndex.build(allColumns, SemanticIdentityHelper.tableIndex(semanticTables));
        Map<Long, Integer> exprCounts = new HashMap<>();
        Map<Long, Integer> testCounts = new HashMap<>();
        for (SemanticJoin j : allJoins) tally(joinCache.get(j.getJoinId()), index, exprCounts);
        for (SemanticExpression ex : allExpressions) {
            tally(expressionCache.get(ex.getExpressionId()), index, exprCounts);
        }
        for (EvalCase t : allTests) tally(testCache.get(t.getId()), index, testCounts);

        Map<Long, ReferenceGraphDto.RefCount> columnCounts = new LinkedHashMap<>();
        for (SemanticColumn el : allColumns) {
            columnCounts.put(el.getColumnId(), ReferenceGraphDto.RefCount.builder()
                    .exprCount(exprCounts.getOrDefault(el.getColumnId(), 0))
                    .testCount(testCounts.getOrDefault(el.getColumnId(), 0))
                    .build());
        }

        Map<Long, ReferenceGraphDto.Refs> expressionRefs = new LinkedHashMap<>();
        for (SemanticExpression ex : allExpressions) {
            expressionRefs.put(ex.getExpressionId(), refsOf(expressionCache.get(ex.getExpressionId()), index));
        }
        Map<Long, ReferenceGraphDto.Refs> joinRefs = new LinkedHashMap<>();
        for (SemanticJoin j : allJoins) joinRefs.put(j.getJoinId(), refsOf(joinCache.get(j.getJoinId()), index));

        return ReferenceGraphDto.builder()
                .columns(columnCounts)
                .expressions(expressionRefs)
                .joins(joinRefs)
                .build();
    }

    // 빈 loader 를 첫 chunk 가 동시에 두드리면 manifest 로드(DB 읽기)가 chunk 크기만큼 겹쳐 커넥션을 그만큼 쥔다 —
    // 그래서 fan-out 전에 이 스레드에서 한 번 읽는다. 실패는 삼킨다: 건별 분석이 같은 이유로 실패해 빈 references 가 된다.
    private static void warmManifest(SqlAnalysisService client) {
        if (client == null || client.semanticLayerLoader() == null) return;
        try {
            client.semanticLayerLoader().loadSemanticLayer();
        } catch (BusinessException e) {
            log.warn("[computeReferenceGraph] manifest load failed — msg={}", e.getMessage());
        }
    }

    /**
     * 계약: 건별 실패(예외)와 null 결과는 던지지 않고 {@link ExprReferences#empty()} 로 채운다. {@code analyze} 는
     * worker 스레드에서 불리므로 바깥 트랜잭션을 보지 못한다.
     */
    private static <K, T> Map<K, ExprReferences> analyzeInParallel(List<T> items, Function<T, K> idOf,
                                                                  Function<T, AnalyzeSqlResult> analyze,
                                                                  String logTag) {
        Map<K, ExprReferences> out = new ConcurrentHashMap<>(Math.max(items.size(), 1));
        int chunkSize = SlExprReferenceBatch.ANALYZE_CHUNK_SIZE;
        for (int i = 0; i < items.size(); i += chunkSize) {
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            for (T item : items.subList(i, Math.min(i + chunkSize, items.size()))) {
                K id = idOf.apply(item);
                futures.add(Async.supplyAsync(() -> analyze.apply(item))
                        .handle((result, err) -> {
                            if (err != null) {
                                log.warn("[{}] analyze failed — id={}, msg={}", logTag, id, err.getMessage());
                                return ExprReferences.empty();
                            }
                            return ExprReferences.from(result);
                        })
                        .thenAccept(refs -> out.put(id, refs)));
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        }
        return out;
    }

    // tally 와 같은 매칭이다 — 여기서 semantic column 으로 풀린 것만 exprCount 에 들어간다.
    private static ReferenceGraphDto.Refs refsOf(ExprReferences refs, ColumnLookupIndex index) {
        Set<Long> columnIds = new LinkedHashSet<>();
        Set<Long> tableIds = new LinkedHashSet<>();
        Set<String> unchecked = new LinkedHashSet<>();
        if (refs != null) {
            for (String table : refs.tables()) {
                index.semanticTables.resolve(table).ifPresent(m -> tableIds.add(m.getTableId()));
            }
            for (ColumnRef ref : refs.columns()) {
                List<SemanticColumn> hits = index.lookup(ref.table(), ref.column());
                for (SemanticColumn el : hits) {
                    columnIds.add(el.getColumnId());
                    tableIds.add(el.getTableId());
                }
                // 한정자가 Semantic Table 로 풀렸는데 column 이 없는 것은 저장 검사가 거부하는 모양이라 여기 오지 않는다 —
                // Drift 로 남았어도 "판정하지 않은 식별자" 가 아니므로 싣지 않는다.
                if (hits.isEmpty() && (ref.table() == null || index.semanticTables.resolve(ref.table()).isEmpty())) {
                    unchecked.add(ref.table() == null ? ref.column() : ref.table() + "." + ref.column());
                }
            }
        }
        return ReferenceGraphDto.Refs.builder()
                .columnIds(new ArrayList<>(columnIds))
                .tableIds(new ArrayList<>(tableIds))
                .unchecked(new ArrayList<>(unchecked))
                .build();
    }

    /**
     * 한 expr 의 references 가 가리키는 semantic column 마다 +1. 한 expr 이 같은 semantic column 을 여러 column
     * 참조로 가리켜도 1 회다 — {@link #containsColumn} 의 per-expr boolean 판정과 같은 셈법.
     */
    private static void tally(ExprReferences refs, ColumnLookupIndex index, Map<Long, Integer> counts) {
        if (refs == null) return;
        Set<Long> matched = new HashSet<>();
        for (ColumnRef ref : refs.columns()) {
            for (SemanticColumn el : index.lookup(ref.table(), ref.column())) {
                matched.add(el.getColumnId());
            }
        }
        for (Long columnId : matched) counts.merge(columnId, 1, Integer::sum);
    }

    // ========== Eval Case 도달 — 편집 뒤 다시 돌릴 범위 ==========

    /**
     * 편집 하나가 닿는 Eval Case. {@code matchedOn} 이 비면 편집 대상을 Semantic Table·Semantic Column 으로 풀지 못했거나
     * 그 본문을 읽지 못한 것이라 "닿는 케이스 없음" 이 아니라 "가리지 못함" 이다 — 호출자는 둘을 구분해 보여야 한다. {@code anyUnanalyzed} 면 Gold SQL 을
     * 분석하지 못한 케이스가 있어 {@code tests} 는 닿는 케이스의 일부일 수 있다.
     */
    record EvalCaseReach(List<String> matchedOn, List<EvalCase> tests, boolean anyUnanalyzed) {
        static EvalCaseReach unresolved() {
            return new EvalCaseReach(List.of(), List.of(), false);
        }
    }

    // Gold SQL 의 판정은 refsOf 다 — 화면이 Semantic Column 마다 보이는 Eval Case 수(testCount)와 agent 가 편집 뒤에 받는
    // 목록이 같은 매칭에서 나와야 둘이 어긋나지 않는다.
    // userId 를 명시하는 이유: agent 스레드엔 SecurityContext 가 없을 수 있다(EvalCaseSqlAnalyzer 클래스doc).

    EvalCaseReach testsReachingColumn(Long versionId, Long columnId, String userId) {
        ReachIndex v = reachIndex(versionId);
        SemanticColumn semanticColumn = v.columnById().get(columnId);
        if (semanticColumn == null) return EvalCaseReach.unresolved();
        return reach(versionId, evalCaseSqlAnalyzer.createShared(versionId, null, userId),
                List.of(v.nameOf(semanticColumn)), refs -> refs.getColumnIds().contains(columnId), v);
    }

    /** 컬럼 여럿을 한 번에 — Gold SQL 분석은 한 번이고, 그 가운데 하나라도 딛는 케이스가 든다. */
    EvalCaseReach testsReachingColumns(Long versionId, Collection<Long> columnIds, String userId) {
        ReachIndex v = reachIndex(versionId);
        List<SemanticColumn> columns = columnIds.stream().map(v.columnById()::get).filter(Objects::nonNull).toList();
        if (columns.size() != columnIds.size()) return EvalCaseReach.unresolved();
        Set<Long> wanted = new HashSet<>(columnIds);
        return reach(versionId, evalCaseSqlAnalyzer.createShared(versionId, null, userId),
                columns.stream().map(v::nameOf).toList(),
                refs -> refs.getColumnIds().stream().anyMatch(wanted::contains), v);
    }

    EvalCaseReach testsReachingTable(Long versionId, Long tableId, String userId) {
        ReachIndex v = reachIndex(versionId);
        SemanticTable semanticTable = v.tableById().get(tableId);
        if (semanticTable == null) return EvalCaseReach.unresolved();
        return reach(versionId, evalCaseSqlAnalyzer.createShared(versionId, null, userId),
                List.of(SemanticIdentityHelper.forTable(semanticTable)), refs -> refs.getTableIds().contains(tableId), v);
    }

    /**
     * join 은 테이블을 잇는 것이라 그 Semantic Table 을 <b>모두</b> 딛는 Gold SQL 만 그 join 을 탈 수 있다. {@code exprs} 는 편집
     * 전·후 본문이다 — 옛 본문으로 이어지던 케이스도 새 본문으로 이어질 케이스도 다시 돌 대상이다.
     */
    EvalCaseReach testsReachingJoin(Long versionId, Collection<String> exprs, String userId) {
        ReachIndex v = reachIndex(versionId);
        SqlAnalysisService client = evalCaseSqlAnalyzer.createShared(versionId, null, userId);
        JoinTables read = joinTableSets(versionId, exprs, client, v);
        List<Set<Long>> tableSets = read.tableSets();
        if (read.anyUnread() || tableSets.isEmpty()) return EvalCaseReach.unresolved();
        Set<Long> named = new LinkedHashSet<>();
        tableSets.forEach(named::addAll);
        return reach(versionId, client, v.semanticTableNames(named),
                refs -> tableSets.stream().anyMatch(s -> refs.getTableIds().containsAll(s)), v);
    }

    /**
     * expression 본문은 Gold SQL 에 이름으로 나오지 않는다(Gold SQL 은 EXPRESSION() 호출만 펴서 보관한다) — 본문이 딛는 Semantic Column 을
     * 하나라도 딛는 케이스가 그 expression 이 쓰일 수 있는 자리다. Semantic Column 으로 풀리는 것이 없으면 Semantic Table 로 본다.
     */
    EvalCaseReach testsReachingExpression(Long versionId, Collection<String> exprs, String userId) {
        ReachIndex v = reachIndex(versionId);
        SqlAnalysisService client = evalCaseSqlAnalyzer.createShared(versionId, null, userId);
        ExpressionTargets read = expressionRefs(versionId, exprs, client, v);
        if (read.anyUnread()) return EvalCaseReach.unresolved();
        Set<Long> columnIds = read.columnIds();
        Set<Long> tableIds = read.tableIds();
        if (!columnIds.isEmpty()) {
            List<String> names = columnIds.stream().map(id -> v.nameOf(v.columnById().get(id))).toList();
            return reach(versionId, client, names,
                    refs -> refs.getColumnIds().stream().anyMatch(columnIds::contains), v);
        }
        if (tableIds.isEmpty()) return EvalCaseReach.unresolved();
        return reach(versionId, client, v.semanticTableNames(tableIds),
                refs -> refs.getTableIds().stream().anyMatch(tableIds::contains), v);
    }

    /** 이름(물리 table·column)으로 가리킨 Semantic Column 을 딛는 Eval Case — 판정은 {@link #testsReachingColumn} 다. */
    EvalCaseReach testsReachingColumnNamed(Long versionId, String table, String column, String userId) {
        ReachIndex v = reachIndex(versionId);
        List<SemanticColumn> semanticColumns = v.index().lookup(table, column);
        if (semanticColumns.isEmpty()) return EvalCaseReach.unresolved();
        Set<Long> columnIds = new LinkedHashSet<>();
        semanticColumns.forEach(el -> columnIds.add(el.getColumnId()));
        return reach(versionId, evalCaseSqlAnalyzer.createShared(versionId, null, userId),
                semanticColumns.stream().map(v::nameOf).toList(),
                refs -> refs.getColumnIds().stream().anyMatch(columnIds::contains), v);
    }

    /**
     * Branch 가 main 과 다른 Semantic Table·Semantic Column·Access Rule·Join·Expression 중 하나라도 닿는 Eval Case — 항목마다 편집
     * 하나의 판정(testsReachingTable·Column·Join·Expression)을 걸어 합친다. 화면의 "이 Branch 가 바꾼" 좁히기와 agent 가
     * 편집 뒤에 받는 목록이 같은 판정이어야 같은 변경에 다른 Eval Case 를 내지 않는다.
     */
    EvalCaseReach testsReachingBranchChange(Long branchVersionId, Long mainVersionId, List<DiffEntry> entries,
                                        String userId) {
        ReachIndex branch = reachIndex(branchVersionId);
        // 지운 Semantic Table·Semantic Column 은 Branch 에 없다 — main 의 카탈로그로 풀어야 그것을 딛던 Gold SQL 이 잡힌다.
        ReachIndex main = Objects.equals(mainVersionId, branchVersionId) ? branch : reachIndex(mainVersionId);
        SqlAnalysisService client = evalCaseSqlAnalyzer.createShared(branchVersionId, null, userId);
        ChangeTargets onBranch = new ChangeTargets(branch);
        ChangeTargets onMain = new ChangeTargets(main);
        Map<String, List<String>> joinExprs = null;
        Map<String, List<String>> expressionExprs = null;
        for (DiffEntry e : entries == null ? List.<DiffEntry>of() : entries) {
            if (e.getCategory() == null || e.getName() == null) continue;
            ChangeTargets at = e.getStatus() == DiffStatus.DELETED ? onMain : onBranch;
            switch (e.getCategory()) {
                case TABLE, ACCESS_RULE -> at.semanticTables(e.getSourceId(), e.getName()).forEach(at::addTable);
                case COLUMN -> {
                    int dot = e.getName().indexOf('.');
                    if (dot <= 0) continue;
                    String column = e.getName().substring(dot + 1);
                    for (SemanticTable m : at.semanticTables(e.getSourceId(), e.getName().substring(0, dot))) {
                        at.v.columnById().values().stream()
                                .filter(el -> m.getTableId().equals(el.getTableId()))
                                .filter(el -> SemanticIdentityHelper.columnMatches(el, column))
                                .forEach(at::addColumn);
                    }
                }
                // 본문은 Branch 와 main 의 것을 다 본다 — 편집 전·후 본문을 다 보는 testsReachingJoin 과 같다.
                case JOIN -> {
                    if (joinExprs == null) {
                        joinExprs = exprsByName(joinRepository.findByVersionIdOrderByNameAsc(branchVersionId),
                                joinRepository.findByVersionIdOrderByNameAsc(mainVersionId),
                                SemanticJoin::getName, SemanticJoin::getExpr);
                    }
                    for (Set<Long> semanticTables : joinTableSets(branchVersionId,
                            joinExprs.getOrDefault(e.getName(), List.of()), client, branch).tableSets()) {
                        onBranch.joinTableSets.add(semanticTables);
                        onBranch.matchedOn.addAll(branch.semanticTableNames(semanticTables));
                    }
                }
                case EXPRESSION -> {
                    if (expressionExprs == null) {
                        expressionExprs = exprsByName(
                                expressionRepository.findByVersionIdOrderByExpressionIdAsc(branchVersionId),
                                expressionRepository.findByVersionIdOrderByExpressionIdAsc(mainVersionId),
                                SemanticExpression::getName, SemanticExpression::getExpr);
                    }
                    ExpressionTargets read = expressionRefs(branchVersionId,
                            expressionExprs.getOrDefault(e.getName(), List.of()), client, branch);
                    if (!read.columnIds().isEmpty()) {
                        read.columnIds().forEach(id -> onBranch.addColumn(branch.columnById().get(id)));
                    } else {
                        read.tableIds().forEach(id -> onBranch.addTable(branch.tableById().get(id)));
                    }
                }
                default -> { }
            }
        }
        Set<String> matchedOn = new LinkedHashSet<>(onBranch.matchedOn);
        matchedOn.addAll(onMain.matchedOn);
        if (matchedOn.isEmpty()) return EvalCaseReach.unresolved();
        return reach(branchVersionId, client, List.copyOf(matchedOn),
                raw -> onBranch.touchedBy(raw) || onMain.touchedBy(raw));
    }

    private static <T> Map<String, List<String>> exprsByName(List<T> onBranch, List<T> onMain,
                                                             Function<T, String> name, Function<T, String> expr) {
        Map<String, List<String>> out = new HashMap<>();
        for (List<T> rows : List.of(onBranch, onMain)) {
            for (T row : rows) {
                String body = expr.apply(row);
                if (name.apply(row) == null || body == null || body.isBlank()) continue;
                List<String> bodies = out.computeIfAbsent(name.apply(row), k -> new ArrayList<>(2));
                if (!bodies.contains(body)) bodies.add(body);
            }
        }
        return out;
    }

    /** Branch diff 의 항목이 가리키는 Semantic Table·Semantic Column — 한 version 의 카탈로그로 푼 것이다. */
    private static final class ChangeTargets {
        private final ReachIndex v;
        private final Set<Long> tableIds = new HashSet<>();
        private final Set<Long> columnIds = new HashSet<>();
        private final List<Set<Long>> joinTableSets = new ArrayList<>();
        private final Set<String> matchedOn = new LinkedHashSet<>();

        private ChangeTargets(ReachIndex v) {
            this.v = v;
        }

        // diff 항목의 이름은 물리 tableName 이다. 소스를 든 항목은 그 소스의 테이블만 — 이름만 같은 다른 소스의 테이블은 아니다.
        List<SemanticTable> semanticTables(Long sourceId, String tableName) {
            return v.tableById().values().stream()
                    .filter(m -> m.getTableName() != null && m.getTableName().equalsIgnoreCase(tableName))
                    .filter(m -> sourceId == null || sourceId.equals(m.getUniverseSourceId()))
                    .toList();
        }

        void addTable(SemanticTable m) {
            if (m == null) return;
            tableIds.add(m.getTableId());
            matchedOn.add(SemanticIdentityHelper.forTable(m));
        }

        void addColumn(SemanticColumn el) {
            if (el == null) return;
            columnIds.add(el.getColumnId());
            matchedOn.add(v.nameOf(el));
        }

        boolean touchedBy(ExprReferences raw) {
            if (tableIds.isEmpty() && columnIds.isEmpty() && joinTableSets.isEmpty()) return false;
            ReferenceGraphDto.Refs refs = refsOf(raw, v.index());
            return refs.getTableIds().stream().anyMatch(tableIds::contains)
                    || refs.getColumnIds().stream().anyMatch(columnIds::contains)
                    || joinTableSets.stream().anyMatch(s -> refs.getTableIds().containsAll(s));
        }
    }

    /** {@code anyUnread} 면 읽지 못한 본문이 있어 {@code tableSets} 는 일부다. */
    private record JoinTables(List<Set<Long>> tableSets, boolean anyUnread) {
    }

    /** {@code anyUnread} 면 읽지 못한 본문이 있어 나머지는 일부다. */
    private record ExpressionTargets(Set<Long> columnIds, Set<Long> tableIds, boolean anyUnread) {
    }

    private JoinTables joinTableSets(Long versionId, Collection<String> exprs, SqlAnalysisService client,
                                     ReachIndex v) {
        List<Set<Long>> tableSets = new ArrayList<>();
        boolean anyUnread = false;
        ExprDialect dialects = ExprDialect.of(slAnalyzerContext, versionId);
        for (String expr : exprs) {
            ExprReferences raw = analyzeJoinExpr(dialects, expr, client);
            if (raw == null) {
                anyUnread = true;
                continue;
            }
            Set<Long> semanticTables = new LinkedHashSet<>(refsOf(raw, v.index()).getTableIds());
            if (!semanticTables.isEmpty()) tableSets.add(semanticTables);
        }
        return new JoinTables(tableSets, anyUnread);
    }

    private ExpressionTargets expressionRefs(Long versionId, Collection<String> exprs,
                                             SqlAnalysisService client, ReachIndex v) {
        Set<Long> columnIds = new LinkedHashSet<>();
        Set<Long> tableIds = new LinkedHashSet<>();
        boolean anyUnread = false;
        ExprDialect dialects = ExprDialect.of(slAnalyzerContext, versionId);
        for (String expr : exprs) {
            ExprReferences raw = analyzeExpressionExpr(dialects, expr, client);
            if (raw == null) {
                anyUnread = true;
                continue;
            }
            ReferenceGraphDto.Refs refs = refsOf(raw, v.index());
            columnIds.addAll(refs.getColumnIds());
            tableIds.addAll(refs.getTableIds());
        }
        return new ExpressionTargets(columnIds, tableIds, anyUnread);
    }

    private EvalCaseReach reach(Long versionId, SqlAnalysisService client, List<String> matchedOn,
                            Predicate<ReferenceGraphDto.Refs> touches, ReachIndex v) {
        return reach(versionId, client, matchedOn, raw -> touches.test(refsOf(raw, v.index())));
    }

    private EvalCaseReach reach(Long versionId, SqlAnalysisService client, List<String> matchedOn,
                            Predicate<ExprReferences> touches) {
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        if (tests.isEmpty()) return new EvalCaseReach(matchedOn, List.of(), false);
        EvalCaseReferenceCache cache = buildEvalCaseReferenceCache(versionId, tests, client);
        List<EvalCase> hit = tests.stream()
                .filter(t -> touches.test(cache.get(t.getId())))
                .toList();
        return new EvalCaseReach(matchedOn, hit, cache.anyUnanalyzed());
    }

    /** @return 읽지 못하면 null — 참조가 없는 것({@link ExprReferences#empty()})과 다르다 */
    private ExprReferences analyzeJoinExpr(ExprDialect dialects, String expr, SqlAnalysisService client) {
        try {
            AnalyzeSqlResult result = dialects.join(joinExprAnalyzer, expr, client).result();
            if (!unread(result)) return ExprReferences.from(result);
            log.warn("[testsReachingJoin] unreadable — expr={}", expr);
            return null;
        } catch (BusinessException e) {
            log.warn("[testsReachingJoin] analyze failed — expr={}, msg={}", expr, e.getMessage(), e);
            return null;
        }
    }

    /** @return 읽지 못하면 null — 참조가 없는 것({@link ExprReferences#empty()})과 다르다 */
    private ExprReferences analyzeExpressionExpr(ExprDialect dialects, String expr, SqlAnalysisService client) {
        try {
            AnalyzeSqlResult result = dialects.expression(expressionExprAnalyzer, expr, client).result();
            if (!unread(result)) return ExprReferences.from(result);
            log.warn("[testsReachingExpression] unreadable — expr={}", expr);
            return null;
        } catch (BusinessException e) {
            log.warn("[testsReachingExpression] analyze failed — expr={}, msg={}", expr, e.getMessage(), e);
            return null;
        }
    }

    private ReachIndex reachIndex(Long versionId) {
        List<SemanticTable> semanticTables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        List<Long> tableIds = semanticTables.stream().map(SemanticTable::getTableId).toList();
        List<SemanticColumn> semanticColumns = tableIds.isEmpty()
                ? List.of()
                : TableScopedQueries.columns(columnRepository, versionId, tableIds);
        Map<Long, SemanticTable> tableById = new HashMap<>();
        for (SemanticTable m : semanticTables) tableById.put(m.getTableId(), m);
        Map<Long, SemanticColumn> columnById = new HashMap<>();
        for (SemanticColumn el : semanticColumns) columnById.put(el.getColumnId(), el);
        return new ReachIndex(tableById, columnById,
                ColumnLookupIndex.build(semanticColumns, SemanticIdentityHelper.tableIndex(semanticTables)));
    }

    private record ReachIndex(Map<Long, SemanticTable> tableById, Map<Long, SemanticColumn> columnById,
                              ColumnLookupIndex index) {
        // agent 가 GetTableSchema 에서 본 이름 그대로 — 편집 인자에 넣던 Table.column 꼴이다.
        String nameOf(SemanticColumn el) {
            SemanticTable m = tableById.get(el.getTableId());
            String table = m != null ? SemanticIdentityHelper.forTable(m) : String.valueOf(el.getTableId());
            return table + "." + SemanticIdentityHelper.forColumn(el);
        }

        List<String> semanticTableNames(Collection<Long> ids) {
            return ids.stream()
                    .map(tableById::get)
                    .filter(Objects::nonNull)
                    .map(SemanticIdentityHelper::forTable)
                    .toList();
        }
    }

    /**
     * (table 식별자, column 식별자) → semantic column 역인덱스.
     *
     * <p>계약: 매칭 규칙이 {@link #containsColumn} 와 같아야 한다 — table 은 {@link TableIndex} 로 semantic table 하나에
     * 귀속하고(여러 semantic table 에 걸린 물리명은 어느 semantic table 도 아니다), column 은 그 semantic table 안에서
     * 물리 column 우선·name 폴백·대소문자 무시({@link #resolveIn}), table 이 없으면 그 column 이름을 가진 semantic table 이
     * 하나일 때만 그 semantic table 의 것. 한쪽만 고치면 reference count 가 조용히 어긋난다.
     */
    static final class ColumnLookupIndex {
        private final TableIndex semanticTables;
        private final Map<String, List<SemanticColumn>> byTableAndColumn;
        private final Map<String, Set<Long>> ownersByColumn;

        private ColumnLookupIndex(TableIndex semanticTables, Map<String, List<SemanticColumn>> byTableAndColumn,
                                  Map<String, Set<Long>> ownersByColumn) {
            this.semanticTables = semanticTables;
            this.byTableAndColumn = byTableAndColumn;
            this.ownersByColumn = ownersByColumn;
        }

        static ColumnLookupIndex build(List<SemanticColumn> semanticColumns, TableIndex semanticTables) {
            Map<String, List<SemanticColumn>> map = new HashMap<>();
            Map<String, Set<Long>> owners = new HashMap<>();
            for (SemanticColumn el : semanticColumns) {
                for (String column : identifiers(el.getName(), el.getColumn())) {
                    map.computeIfAbsent(key(el.getTableId(), column), k -> new ArrayList<>()).add(el);
                    owners.computeIfAbsent(column, k -> new HashSet<>()).add(el.getTableId());
                }
            }
            return new ColumnLookupIndex(semanticTables, map, owners);
        }

        /** 그 column 이름을 가진 semantic table 이 이것 하나뿐인가. */
        boolean soleOwner(String column, SemanticTable semanticTable) {
            Set<Long> owners = owners(column);
            return owners.size() == 1 && owners.contains(semanticTable.getTableId());
        }

        /** 그 column 이름을 이 semantic table 과 다른 semantic table 이 나눠 가졌는가. */
        boolean sharedOwner(String column, SemanticTable semanticTable) {
            Set<Long> owners = owners(column);
            return owners.size() > 1 && owners.contains(semanticTable.getTableId());
        }

        /** 그 column 이름을 가진 다른 semantic table 로 풀리는 이름 전부(소문자). */
        List<String> otherOwnerNames(String column, SemanticTable semanticTable) {
            return semanticTables.keys().stream()
                    .filter(name -> !semanticTables.refersTo(name, semanticTable) && !lookup(name, column).isEmpty())
                    .toList();
        }

        private Set<Long> owners(String column) {
            if (column == null) return Set.of();
            return ownersByColumn.getOrDefault(column.toLowerCase(Locale.ROOT), Set.of());
        }

        List<SemanticColumn> lookup(String table, String column) {
            if (column == null) return List.of();
            if (table == null) {
                Set<Long> owners = owners(column);
                return owners.size() == 1 ? resolveIn(owners.iterator().next(), column) : List.of();
            }
            SemanticTable semanticTable = semanticTables.resolve(table).orElse(null);
            if (semanticTable == null) return List.of();
            return resolveIn(semanticTable.getTableId(), column);
        }

        /**
         * 그 semantic table 안에서 column 이름이 가리키는 semantic column. 물리 column 이 이기고 — 질의 표면에서 내려간
         * 컬럼의 것도 — semantic 이름은 폴백이다. 양방향으로 아무거나 맞추면 다른 컬럼의 물리 column 과 같은 semantic
         * 이름을 가진 컬럼이 그 물리 column 을 읽는 본문까지 제 것으로 센다 — 저장 검사는 물리 column 으로 푸는데
         * cascade 는 그 본문을 지우거나 고쳐 써서 다른 컬럼을 읽게 만든다.
         */
        List<SemanticColumn> resolveIn(Long tableId, String column) {
            if (column == null) return List.of();
            List<SemanticColumn> hits = byTableAndColumn.get(key(tableId, column.toLowerCase(Locale.ROOT)));
            if (hits == null) return List.of();
            List<SemanticColumn> physical = hits.stream()
                    .filter(el -> el.getColumn() != null && el.getColumn().equalsIgnoreCase(column))
                    .toList();
            return physical.isEmpty() ? hits : physical;
        }

        private static List<String> identifiers(String primary, String fallback) {
            List<String> out = new ArrayList<>(2);
            if (primary != null) out.add(primary.toLowerCase(Locale.ROOT));
            if (fallback != null) {
                String lower = fallback.toLowerCase(Locale.ROOT);
                if (!out.contains(lower)) out.add(lower);
            }
            return out;
        }

        private static String key(Long tableId, String column) {
            // '\0' — 식별자에 나올 수 없는 구분자. 반드시 이 이스케이프로 쓸 것 —
            // 유니코드 이스케이프(backslash-u 0000)로 쓰면 Java 가 렉싱 전에 실제 NUL
            // 문자로 치환해 소스가 깨진다.
            return String.valueOf(tableId) + '\0' + column;
        }
    }

    // ========== Inactive (DEPRECATED) / delete cascade ==========

    /**
     * semantic column 이 DEPRECATED 로 전환될 때(import-from-db DDL drift), 또는 semantic column 이 물리 삭제될 때
     * 그를 참조하는 Expression / Join 을 dependent 로 산출.
     *
     * <p>호출 경로는 셋이다 — DEPRECATED(import) · 물리 DELETE · <b>EXCLUDED 전이</b>. 마지막은 그
     * 컬럼이 질의 표면에서 내려가 그것을 가리키던 식이 그 순간부터 유효하지 않기 때문이다.
     *
     * <p><b>함정 — EXCLUDED 를 이 cascade 에서 빼지 말 것.</b> "가역 숨김이니 dependent 는 남긴다"
     * 로 두었던 적이 있는데, 그 가역이 dependent 쪽에는 존재할 수 없다: expression·join 에는 상태
     * 축이 없어 가려질 방법이 없고, 남기면 숨긴 컬럼의 이름이 그 식을 통해 프롬프트로 그대로 샌다.
     * 처리 정책: {@link #executeInactiveCascade(InactiveCascadeImpact)} 가 둘 다 cascade-delete.
     */
    InactiveCascadeImpact computeImpactForColumns(Long versionId, SemanticTable semanticTable,
                                                    List<SemanticColumn> semanticColumns) {
        if (semanticColumns == null || semanticColumns.isEmpty()) return InactiveCascadeImpact.empty(versionId);
        Map<SemanticTable, List<SemanticColumn>> single = new LinkedHashMap<>();
        single.put(semanticTable, semanticColumns);
        return computeImpactsForColumns(versionId, single).get(0);
    }

    /** semantic table 전체를 cascade 대상으로 dependent 산출 (Expression / Join). */
    InactiveCascadeImpact computeImpactForTable(Long versionId, SemanticTable semanticTable) {
        if (semanticTable == null) return InactiveCascadeImpact.empty(versionId);
        return computeImpacts(versionId, List.of(semanticTable), Map.of()).get(0);
    }

    /** 여러 semantic table 의 컬럼이 한꺼번에 내려갈 때의 산출 — 빈 목록인 semantic table 은 결과에서 빠진다. */
    public List<InactiveCascadeImpact> computeImpactsForColumns(Long versionId,
                                                         Map<SemanticTable, List<SemanticColumn>> columnsByTable) {
        return computeImpacts(versionId, List.of(), columnsByTable);
    }

    /**
     * 사라지는 semantic table 과 내려가는 컬럼을 한 배치로 산출한다. 결과 순서: {@code goneTables} 의 impact 가 먼저,
     * 이어서 빈 목록이 아닌 {@code columnsByTable} 항목의 impact 가 입력 순서대로.
     *
     * <p>why: 참조 캐시(join·expression 분석)는 version 전체를 훑는다. 대상마다 따로 부르면 import·merge 처럼
     * semantic table 이 수백 개인 배치에서 같은 분석이 대상 수만큼 반복된다.
     */
    List<InactiveCascadeImpact> computeImpacts(Long versionId, List<SemanticTable> goneTables,
                                               Map<SemanticTable, List<SemanticColumn>> columnsByTable) {
        List<InactiveCascadeImpact> impacts = new ArrayList<>();
        if (goneTables.isEmpty() && columnsByTable.values().stream().allMatch(List::isEmpty)) return impacts;

        List<SemanticTable> scope = new ArrayList<>(goneTables);
        scope.addAll(columnsByTable.keySet());
        References refs = references(versionId, scope, columnsOf(columnsByTable));
        for (SemanticTable semanticTable : goneTables) {
            impacts.add(impactForTable(refs, semanticTable));
        }
        for (Map.Entry<SemanticTable, List<SemanticColumn>> entry : columnsByTable.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            impacts.add(impactForColumns(refs, entry.getKey(), entry.getValue(), true));
        }
        return impacts;
    }

    /**
     * import 미리보기 — 원소 하나하나의 dependent 와 semantic table 합계를 한 벌의 참조 캐시로 센다. semantic table id 로 찾고,
     * 빈 목록인 semantic table 은 결과에 없다.
     *
     * <p>계약: 여기의 impact 는 {@code citingDescriptions} 가 비어 있다 — 표시용 수만 낸다.
     * {@link #executeInactiveCascade} 에 넘길 impact 는 {@link #computeImpactsForColumns} 로 산출할 것.
     */
    public Map<Long, ColumnImpacts> computeImpactsPerColumn(Long versionId,
                                                       Map<SemanticTable, List<SemanticColumn>> columnsByTable) {
        Map<Long, ColumnImpacts> result = new HashMap<>();
        if (columnsByTable.values().stream().allMatch(List::isEmpty)) return result;

        References refs = references(versionId, columnsByTable.keySet(), columnsOf(columnsByTable));
        for (Map.Entry<SemanticTable, List<SemanticColumn>> entry : columnsByTable.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            SemanticTable semanticTable = entry.getKey();
            Map<Long, InactiveCascadeImpact> byColumnId = new LinkedHashMap<>();
            for (SemanticColumn el : entry.getValue()) {
                byColumnId.put(el.getColumnId(), impactForColumns(refs, semanticTable, List.of(el), false));
            }
            result.put(semanticTable.getTableId(),
                    new ColumnImpacts(impactForColumns(refs, semanticTable, entry.getValue(), false), byColumnId));
        }
        return result;
    }

    public record ColumnImpacts(InactiveCascadeImpact total, Map<Long, InactiveCascadeImpact> byColumnId) {
    }

    /** 한 version 의 join·expression 을 한 번씩 분석한 결과 — cascade 산출이 대상마다 나눠 쓴다. */
    private record References(Long versionId, TableIndex semanticTables, ColumnLookupIndex semanticColumns,
                              List<SemanticJoin> joins, JoinReferenceCache joinCache,
                              List<SemanticExpression> expressions, ExpressionReferenceCache exprCache,
                              ExpressionCallGraph calls) {
    }

    private static List<SemanticColumn> columnsOf(Map<SemanticTable, List<SemanticColumn>> columnsByTable) {
        List<SemanticColumn> out = new ArrayList<>();
        columnsByTable.values().forEach(out::addAll);
        return out;
    }

    private References references(Long versionId, Collection<SemanticTable> mustInclude,
                                  Collection<SemanticColumn> mustIncludeColumns) {
        TableIndex semanticTables = tableIndex(versionId, mustInclude);
        ColumnLookupIndex semanticColumns = columnIndex(versionId, semanticTables, mustIncludeColumns);
        ExprDialect dialects = ExprDialect.of(slAnalyzerContext, versionId);
        List<SemanticJoin> allJoins = joinRepository.findByVersionIdOrderByNameAsc(versionId);
        JoinReferenceCache joinCache = buildJoinReferenceCache(allJoins, sharedAnalyzeClient(versionId, allJoins),
                dialects);
        List<SemanticExpression> allExpressions = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        SqlAnalysisService expressionClient = sharedAnalyzeClient(versionId, allExpressions);
        ExpressionReferenceCache exprCache = buildExpressionReferenceCache(allExpressions, expressionClient, dialects);
        // 호출 그래프는 캐시가 읽은 방언을 그대로 쓴다 — 같은 본문을 다른 방언으로 다시 읽지 않는다.
        ExpressionCallGraph graph = allExpressions.stream().anyMatch(e -> ExpressionCallGraph.mayCall(e.getExpr()))
                ? ExpressionCallGraph.of(allExpressions, dialectOfExpression(dialects, expressionClient))
                : ExpressionCallGraph.of(allExpressions, (Dialect) null);
        return new References(versionId, semanticTables, semanticColumns, allJoins, joinCache, allExpressions,
                exprCache, graph);
    }

    private InactiveCascadeImpact impactForTable(References refs, SemanticTable semanticTable) {
        Long versionId = refs.versionId();
        TableIndex semanticTables = refs.semanticTables();
        List<SemanticColumn> columnsOfTable = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(semanticTable.getVersionId(), semanticTable.getTableId());

        ColumnLookupIndex semanticColumns = refs.semanticColumns();
        List<SemanticJoin> dependentJoins = refs.joins().stream()
                .filter(j -> joinReferencesTable(j, refs.joinCache(), semanticTable, semanticTables)
                        || namesBareColumnOf(refs.joinCache().get(j.getJoinId()), semanticTable, semanticColumns))
                .toList();
        List<SemanticExpression> dependentExpressions = refs.calls().withCallers(
                refs.expressions().stream()
                        .filter(e -> expressionReferencesTable(e, refs.exprCache(), semanticTable, semanticTables)
                                || namesBareColumnOf(refs.exprCache().get(e.getExpressionId()), semanticTable,
                                        semanticColumns))
                        .toList());

        // semantic table 이 사라지면 자기 설명과 자기 컬럼 설명도 함께 사라지므로 그 밖의 설명만 본다.
        List<String> tableKeys = tableKeys(semanticTable, semanticTables);
        Set<Long> ownColumnIds = new HashSet<>();
        for (SemanticColumn el : columnsOfTable) ownColumnIds.add(el.getColumnId());
        CitingDescriptions citing = findCitingDescriptions(versionId,
                orCitesGone(text -> DescriptionCitations.citesTable(text, tableKeys), dependentExpressions),
                Set.of(semanticTable.getTableId()), ownColumnIds)
                .without(dependentExpressions, dependentJoins);
        Unanalyzed unanalyzed = unanalyzedNaming(refs.joins(), refs.joinCache(), refs.expressions(), refs.exprCache(),
                dependentExpressions, List.of(Objects.toString(semanticTable.getName(), ""),
                        Objects.toString(semanticTable.getTableName(), "")))
                .plus(sharedBareColumns(refs, semanticTable, null, dependentExpressions, dependentJoins));

        return new InactiveCascadeImpact(versionId, columnsOfTable, dependentExpressions, dependentJoins, citing,
                List.of(), unanalyzed);
    }

    private InactiveCascadeImpact impactForColumns(References refs, SemanticTable semanticTable,
                                                    List<SemanticColumn> semanticColumns, boolean withCiting) {
        Long versionId = refs.versionId();
        TableIndex semanticTables = refs.semanticTables();
        List<SemanticJoin> dependentJoins = new ArrayList<>();
        for (SemanticJoin j : refs.joins()) {
            for (SemanticColumn el : semanticColumns) {
                if (joinReferencesColumn(j, refs.joinCache(), semanticTable, el, semanticTables,
                        refs.semanticColumns())) {
                    dependentJoins.add(j);
                    break;
                }
            }
        }

        List<SemanticExpression> directExpressions = new ArrayList<>();
        for (SemanticExpression ex : refs.expressions()) {
            for (SemanticColumn el : semanticColumns) {
                if (expressionReferencesColumn(ex, refs.exprCache(), semanticTable, el, semanticTables,
                        refs.semanticColumns())) {
                    directExpressions.add(ex);
                    break;
                }
            }
        }
        List<SemanticExpression> dependentExpressions = refs.calls().withCallers(directExpressions);
        if (!withCiting) {
            return new InactiveCascadeImpact(versionId, semanticColumns, dependentExpressions, dependentJoins);
        }
        List<String> columnNames = new ArrayList<>();
        for (SemanticColumn el : semanticColumns) {
            columnNames.add(Objects.toString(el.getName(), ""));
            columnNames.add(Objects.toString(el.getColumn(), ""));
        }
        Unanalyzed unanalyzed = unanalyzedNaming(refs.joins(), refs.joinCache(), refs.expressions(), refs.exprCache(),
                dependentExpressions, columnNames)
                .plus(sharedBareColumns(refs, semanticTable, semanticColumns, dependentExpressions, dependentJoins));

        List<String> tableKeys = tableKeys(semanticTable, semanticTables);
        List<String> columnKeys = new ArrayList<>();
        Set<Long> targetIds = new HashSet<>();
        for (SemanticColumn el : semanticColumns) {
            columnKeys.add(el.getName());
            columnKeys.add(el.getColumn());
            targetIds.add(el.getColumnId());
        }
        CitingDescriptions citing = findCitingDescriptions(versionId,
                orCitesGone(text -> DescriptionCitations.citesColumn(text, tableKeys, columnKeys),
                        dependentExpressions),
                Set.of(), targetIds)
                .without(dependentExpressions, dependentJoins);

        return new InactiveCascadeImpact(versionId, semanticColumns, dependentExpressions, dependentJoins, citing,
                List.of(), unanalyzed);
    }

    // 대상과 함께 지워지는 expression 을 [[이름]] 으로 인용한 설명도 고치지 않고 남는다 — 대상의 인용만 찾으면 그것은
    // preview 에 오르지 않고, 지운 뒤 검사에서야 깨진 인용으로 드러난다.
    static Predicate<String> orCitesGone(Predicate<String> citesTarget, List<SemanticExpression> goneExpressions) {
        if (goneExpressions.isEmpty()) return citesTarget;
        Set<String> goneNames = new HashSet<>();
        for (SemanticExpression e : goneExpressions) {
            if (e.getName() != null) goneNames.add(e.getName());
        }
        return citesTarget.or(text -> DescriptionCitations.citesAnyName(text, goneNames));
    }

    // 분석하지 못한 본문은 참조가 없는 것이 아니라 모르는 것이다 — 빈 references 로 두면 impact 가 비어 확인 없이
    // 진행되고, 사라진 컬럼이나 옛 이름을 든 본문이 아무 말 없이 남는다. 파서가 실패한 자리라 낱말로 맞추고(ruleNamesAny)
    // 덜 잡는 쪽보다 더 잡는 쪽을 택한다: cascade 는 이것을 지우거나 고치지 않고 preview 에 보이기만 한다.
    private static Unanalyzed unanalyzedNaming(List<SemanticJoin> joins, JoinReferenceCache joinCache,
                                               List<SemanticExpression> expressions,
                                               ExpressionReferenceCache exprCache,
                                               List<SemanticExpression> dependentExpressions,
                                               Collection<String> names) {
        Set<String> lowerNames = new HashSet<>();
        for (String name : names) {
            if (name != null && !name.isBlank()) lowerNames.add(name.toLowerCase(Locale.ROOT));
        }
        if (lowerNames.isEmpty()) return Unanalyzed.none();
        Set<Long> dependentIds = new HashSet<>();
        for (SemanticExpression e : dependentExpressions) dependentIds.add(e.getExpressionId());
        List<SemanticJoin> unanalyzedJoins = joins.stream()
                .filter(j -> joinCache.unanalyzed(j.getJoinId()))
                .filter(j -> ruleNamesAny(j.getExpr(), lowerNames))
                .toList();
        List<SemanticExpression> unanalyzedExpressions = expressions.stream()
                .filter(e -> exprCache.unanalyzed(e.getExpressionId()))
                .filter(e -> !dependentIds.contains(e.getExpressionId()))
                .filter(e -> ruleNamesAny(e.getExpr(), lowerNames))
                .toList();
        return new Unanalyzed(unanalyzedExpressions, unanalyzedJoins);
    }

    /** {@code targets} 가 null 이면 대상 semantic table 의 어느 컬럼이든 본다({@link #namesSharedBareColumn}). */
    private static Unanalyzed sharedBareColumns(References refs, SemanticTable semanticTable, List<SemanticColumn> targets,
                                                List<SemanticExpression> dependentExpressions,
                                                List<SemanticJoin> dependentJoins) {
        return sharedBareColumns(refs.joins(), refs.joinCache(), refs.expressions(), refs.exprCache(),
                refs.semanticColumns(), semanticTable, targets, dependentExpressions, dependentJoins);
    }

    private static Unanalyzed sharedBareColumns(List<SemanticJoin> allJoins, JoinReferenceCache joinCache,
                                                List<SemanticExpression> allExpressions,
                                                ExpressionReferenceCache exprCache, ColumnLookupIndex semanticColumns,
                                                SemanticTable semanticTable, List<SemanticColumn> targets,
                                                List<SemanticExpression> dependentExpressions,
                                                List<SemanticJoin> dependentJoins) {
        Set<Long> dependentExpressionIds = new HashSet<>();
        for (SemanticExpression e : dependentExpressions) dependentExpressionIds.add(e.getExpressionId());
        Set<Long> dependentJoinIds = new HashSet<>();
        for (SemanticJoin j : dependentJoins) dependentJoinIds.add(j.getJoinId());
        List<SemanticExpression> expressions = allExpressions.stream()
                .filter(e -> !dependentExpressionIds.contains(e.getExpressionId()))
                .filter(e -> namesSharedBareColumn(exprCache.get(e.getExpressionId()), semanticTable, targets,
                        semanticColumns))
                .toList();
        List<SemanticJoin> joins = allJoins.stream()
                .filter(j -> !dependentJoinIds.contains(j.getJoinId()))
                .filter(j -> namesSharedBareColumn(joinCache.get(j.getJoinId()), semanticTable, targets,
                        semanticColumns))
                .toList();
        return new Unanalyzed(expressions, joins);
    }

    /**
     * Per-edit cascade 실행 — Expression / Join 을 정리.
     */
    public void executeInactiveCascade(InactiveCascadeImpact impact) {
        if (impact == null || impact.isEmpty()) return;
        if (!impact.dependentExpressions().isEmpty()) {
            expressionRepository.deleteAllInBatch(impact.dependentExpressions());
        }
        if (!impact.dependentJoins().isEmpty()) {
            joinRepository.deleteAllInBatch(impact.dependentJoins());
        }
    }

    /**
     * @param citingDescriptions 사라지는 대상을 인용한 설명 — 지우거나 고치지 않고 preview 에 보이기만 한다.
     *                           남은 인용은 검사가 "가리킬 대상이 없는 인용" 으로 잡는다.
     */
    public record InactiveCascadeImpact(
            Long versionId,
            List<SemanticColumn> targetColumns,
            List<SemanticExpression> dependentExpressions,
            List<SemanticJoin> dependentJoins,
            CitingDescriptions citingDescriptions,
            List<SemanticAccessRule> accessRules,
            Unanalyzed unanalyzed) {

        public InactiveCascadeImpact(Long versionId, List<SemanticColumn> targetColumns,
                              List<SemanticExpression> dependentExpressions, List<SemanticJoin> dependentJoins,
                              CitingDescriptions citingDescriptions, List<SemanticAccessRule> accessRules) {
            this(versionId, targetColumns, dependentExpressions, dependentJoins, citingDescriptions, accessRules,
                    Unanalyzed.none());
        }

        public InactiveCascadeImpact(Long versionId, List<SemanticColumn> targetColumns,
                              List<SemanticExpression> dependentExpressions, List<SemanticJoin> dependentJoins,
                              CitingDescriptions citingDescriptions) {
            this(versionId, targetColumns, dependentExpressions, dependentJoins, citingDescriptions, List.of());
        }

        public InactiveCascadeImpact(Long versionId, List<SemanticColumn> targetColumns,
                              List<SemanticExpression> dependentExpressions, List<SemanticJoin> dependentJoins) {
            this(versionId, targetColumns, dependentExpressions, dependentJoins, CitingDescriptions.none());
        }

        public static InactiveCascadeImpact empty(Long versionId) {
            return new InactiveCascadeImpact(versionId, List.of(), List.of(), List.of());
        }

        /**
         * @param rules 대상 열을 쓰는 Access Rule — preview 에 보이고 확인을 요구할 뿐 cascade 가 지우거나 고치지 않는다
         */
        InactiveCascadeImpact withAccessRules(List<SemanticAccessRule> rules) {
            return new InactiveCascadeImpact(versionId, targetColumns, dependentExpressions, dependentJoins,
                    citingDescriptions, rules == null ? List.of() : List.copyOf(rules), unanalyzed);
        }

        /**
         * preview 에 보일 것이 있는가 — 삭제는 이것으로 멈추고, EXCLUDED 전이는 {@link #stopsExclusion()} 로 멈춘다.
         * {@code targetColumns} 는 보지 않는다: 사라질 대상 자신이다.
         */
        boolean isEmpty() {
            return dependentExpressions.isEmpty() && dependentJoins.isEmpty() && citingDescriptions.isEmpty()
                    && accessRules.isEmpty() && unanalyzed.isEmpty();
        }

        /**
         * EXCLUDED 전이가 cascade 없이 멈추고 preview 를 돌려줘야 하는가 — 걷힐 dependent, 그 컬럼을 쓰는 Access Rule,
         * 대상 이름을 담았는데 분석하지 못한 본문(dependent 인지 모른다)이 있을 때.
         */
        boolean stopsExclusion() {
            // 인용 설명은 세지 않는다 — 지우지도 고치지도 않고 남으며 검사가 "숨긴 대상을 인용" 으로 잡는다. 그것만으로
            // 멈추면 걷힐 것이 없는 전환이 확인을 요구한다. preview 가 설 때는 함께 보인다.
            return !dependentExpressions.isEmpty() || !dependentJoins.isEmpty()
                    || !accessRules.isEmpty() || !unanalyzed.isEmpty();
        }
    }

    /**
     * 참조를 뽑지 못했는데 본문이 대상 이름을 담은 expression·join, 그리고 한정자 없이 쓴 대상 컬럼 이름을 다른 semantic table 도
     * 가져 어느 쪽 참조인지 모르는 것 — cascade 는 지우거나 고치지 않고 preview 에 보이기만 한다.
     */
    record Unanalyzed(List<SemanticExpression> expressions, List<SemanticJoin> joins) {

        static Unanalyzed none() {
            return new Unanalyzed(List.of(), List.of());
        }

        Unanalyzed plus(Unanalyzed other) {
            if (other.isEmpty()) return this;
            List<SemanticExpression> e = new ArrayList<>(expressions);
            e.addAll(other.expressions());
            List<SemanticJoin> j = new ArrayList<>(joins);
            j.addAll(other.joins());
            return new Unanalyzed(e, j);
        }

        boolean isEmpty() {
            return expressions.isEmpty() && joins.isEmpty();
        }
    }

    // ========== Rename cascade ==========

    /**
     * semantic column / semantic table name 변경 시 본문에 OLD wrapper name 을 박은 expression / join /
     * evalCase 를 식별.
     *
     * <p>Semantic Column rename: scope semantic table 의 alias 로 qualified 또는 unqualified 인 column
     * 토큰 중 이 semantic column 으로 풀리는 것만 대상이다 ({@link ColumnLookupIndex#resolveIn} — 물리 column 우선).
     * 다른 semantic table 의 동명 컬럼은 보호된다.
     * Semantic Table rename: semantic table 의 table 식별자 자체를 참조하는 모든 SQL 이 대상.
     */
    RenameCascadeImpact computeRenameImpact(Long versionId, RenameKind kind, SemanticTable semanticTable,
                                             SemanticColumn semanticColumn, String oldName) {
        if (oldName == null || oldName.isBlank()) return RenameCascadeImpact.empty(versionId);

        // rewriter scope 로 전달할 단일 식별자 (display-name 의미). reference matching 은
        // 아래 모든 호출에서 semantic table 통째로 양방향(name / 그 semantic table 로만 풀리는 tableName) 매칭한다.
        String scopeKey = SemanticIdentityHelper.forTable(semanticTable);

        TableIndex semanticTables = tableIndex(versionId, List.of(semanticTable));
        List<SemanticJoin> allJoins = joinRepository.findByVersionIdOrderByNameAsc(versionId);
        JoinReferenceCache joinCache = buildJoinReferenceCache(versionId, allJoins);

        List<SemanticExpression> allExpressions = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        ExpressionReferenceCache exprCache = buildExpressionReferenceCache(versionId, allExpressions);

        List<SemanticJoin> dependentJoins;
        List<SemanticExpression> dependentExpressions;
        Unanalyzed sharedBare = Unanalyzed.none();
        List<String> otherOwners = List.of();

        if (kind == RenameKind.TABLE) {
            dependentJoins = allJoins.stream()
                    .filter(j -> joinReferencesTable(j, joinCache, semanticTable, semanticTables))
                    .toList();
            dependentExpressions = allExpressions.stream()
                    .filter(e -> expressionReferencesTable(e, exprCache, semanticTable, semanticTables))
                    .toList();
        } else {
            // COLUMN
            ColumnLookupIndex semanticColumns = columnIndex(versionId, semanticTables, List.of(semanticColumn));
            if (readsAnotherColumn(semanticColumns, semanticTable, semanticColumn, oldName)) {
                // 옛 이름이 이 semantic table 의 다른 컬럼의 물리 column 이면 본문의 그 이름은 그 컬럼을 읽는다 — 이 컬럼을
                // 그 이름으로 부르는 본문은 없고, 고쳐 쓰면 다른 컬럼을 읽던 자리가 이 컬럼을 읽게 된다.
                dependentJoins = List.of();
                dependentExpressions = List.of();
            } else {
                dependentJoins = allJoins.stream()
                        .filter(j -> joinReferencesColumn(j, joinCache, semanticTable, semanticColumn, semanticTables,
                                semanticColumns))
                        .toList();
                dependentExpressions = allExpressions.stream()
                        .filter(e -> expressionReferencesColumn(e, exprCache, semanticTable, semanticColumn,
                                semanticTables, semanticColumns))
                        .toList();
            }
            otherOwners = semanticColumns.otherOwnerNames(oldName, semanticTable);
            // 다른 semantic table 도 가진 이름을 한정자 없이 쓴 본문은 어느 쪽 참조인지 몰라 고쳐 쓰지 않는다 — 그래도
            // preview 에는 보인다. 안 보이면 확인 없이 rename 되고 그 본문은 옛 이름을 든 채 아무 말 없이 남는다.
            sharedBare = sharedBareColumns(allJoins, joinCache, allExpressions, exprCache, semanticColumns,
                    semanticTable, List.of(semanticColumn), dependentExpressions, dependentJoins);
        }

        // 자기 설명도 대상이다 — 자기 이름을 인용한 설명이 rename 뒤 옛 이름을 가리키면 안 된다.
        List<String> tableKeys = tableKeys(semanticTable, semanticTables);
        Predicate<String> cites = kind == RenameKind.TABLE
                ? text -> DescriptionCitations.citesTable(text, List.of(oldName))
                : text -> DescriptionCitations.citesColumn(text, tableKeys, List.of(oldName));
        CitingDescriptions citing = findCitingDescriptions(versionId, cites, Set.of(), Set.of());
        Unanalyzed unanalyzed = unanalyzedNaming(allJoins, joinCache, allExpressions, exprCache, dependentExpressions,
                List.of(oldName)).plus(sharedBare);

        Map<Long, String> expressionsReadIn = new HashMap<>();
        for (SemanticExpression e : dependentExpressions) {
            putDialect(expressionsReadIn, e.getExpressionId(), exprCache.dialect(e.getExpressionId()));
        }
        Map<Long, String> joinsReadIn = new HashMap<>();
        for (SemanticJoin j : dependentJoins) {
            putDialect(joinsReadIn, j.getJoinId(), joinCache.dialect(j.getJoinId()));
        }
        return new RenameCascadeImpact(versionId, kind, scopeKey, oldName,
                dependentExpressions, dependentJoins, tableKeys, otherOwners, citing, unanalyzed,
                new ReadDialects(expressionsReadIn, joinsReadIn));
    }

    private static boolean readsAnotherColumn(ColumnLookupIndex semanticColumns, SemanticTable semanticTable,
                                              SemanticColumn semanticColumn, String name) {
        List<SemanticColumn> read = semanticColumns.resolveIn(semanticTable.getTableId(), name);
        return !read.isEmpty() && read.stream().noneMatch(el -> sameColumn(el, semanticColumn));
    }

    /**
     * impact 의 dependent expression / join 본문을 식별자 치환으로 OLD → NEW 바꿔 저장한다.
     * impact 가 비었으면 no-op.
     */
    void executeRenameCascade(RenameCascadeImpact impact, String newName) {
        if (impact == null || impact.isEmpty()) return;
        if (newName == null || newName.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "newName is blank");
        }

        SqlIdentifierRewriter.Kind rewriterKind = impact.kind() == RenameKind.TABLE
                ? SqlIdentifierRewriter.Kind.TABLE
                : SqlIdentifierRewriter.Kind.COLUMN;
        // COLUMN rename 만 scope 를 쓴다 — 본문은 그 semantic table 을 이름으로도 물리 테이블 이름으로도 한정할 수 있다.
        List<String> scope = impact.kind() == RenameKind.COLUMN ? impact.tableKeys() : List.of();

        // 본문은 영향을 판정할 때 읽은 방언으로 고쳐 쓴다 — 다른 방언으로 읽으면 판정한 자리와 고치는 자리가 갈린다.
        for (SemanticExpression expr : impact.dependentExpressions()) {
            String dialect = impact.readIn().expression(expr.getExpressionId());
            String rewritten = dialect == null
                    ? sqlIdentifierRewriter.renameInExpression(impact.versionId(), expr.getExpr(),
                            rewriterKind, impact.oldName(), newName, scope, impact.otherOwners())
                    : sqlIdentifierRewriter.renameInExpression(Dialect.of(dialect), expr.getExpr(),
                            rewriterKind, impact.oldName(), newName, scope, impact.otherOwners());
            if (rewritten != null && !rewritten.equals(expr.getExpr())) {
                expr.setExpr(rewritten);
            }
        }
        if (!impact.dependentExpressions().isEmpty()) {
            expressionRepository.saveAll(impact.dependentExpressions());
        }

        for (SemanticJoin join : impact.dependentJoins()) {
            String dialect = impact.readIn().join(join.getJoinId());
            String rewritten = dialect == null
                    ? sqlIdentifierRewriter.renameInJoin(impact.versionId(), join.getExpr(),
                            rewriterKind, impact.oldName(), newName, scope, impact.otherOwners())
                    : sqlIdentifierRewriter.renameInJoin(Dialect.of(dialect), join.getExpr(),
                            rewriterKind, impact.oldName(), newName, scope, impact.otherOwners());
            if (rewritten != null && !rewritten.equals(join.getExpr())) {
                join.setExpr(rewritten);
            }
        }
        if (!impact.dependentJoins().isEmpty()) {
            joinRepository.saveAll(impact.dependentJoins());
        }

        rewriteCitingDescriptions(impact.citingDescriptions(),
                text -> renameCitations(impact, text, newName));
    }

    /**
     * expression·join 의 이름이 바뀌었을 때 그 이름을 {@code [[이름]]} 으로 인용한 설명들을 새 이름으로 고쳐 쓴다 —
     * 테이블·컬럼 설명과 다른 expression·join 의 주석이 대상이다.
     */
    void renameNameCitations(Long versionId, String oldName, String newName) {
        renameNameCitations(versionId, oldName, newName, null);
    }

    /** @param skipContextId 본문을 고치지 않을 custom context — 이름이 바뀌는 그 항목은 자기 저장 경로가 본문을 쓴다 */
    void renameNameCitations(Long versionId, String oldName, String newName, Long skipContextId) {
        if (oldName == null || newName == null || oldName.equals(newName)) return;
        CitingDescriptions found = findCitingDescriptions(versionId,
                text -> DescriptionCitations.citesName(text, oldName), Set.of(), Set.of());
        CitingDescriptions citing = skipContextId == null ? found : new CitingDescriptions(found.semanticTables(),
                found.semanticColumns(), found.expressions(), found.joins(),
                found.contexts().stream().filter(c -> !skipContextId.equals(c.id())).toList());
        rewriteCitingDescriptions(citing, text -> DescriptionCitations.renameName(text, oldName, newName));
    }

    /** rename 이 설명 속 인용을 어떻게 고쳐 쓰는가 — 저장 경로가 dto 로 받은 설명에도 같은 규칙을 건다. */
    static String renameCitations(RenameCascadeImpact impact, String text, String newName) {
        return impact.kind() == RenameKind.TABLE
                ? DescriptionCitations.renameTable(text, impact.oldName(), newName)
                : DescriptionCitations.renameColumn(text, impact.tableKeys(), impact.oldName(), newName);
    }

    enum RenameKind { COLUMN, TABLE }

    /** 영향 목록의 본문을 읽은 방언 — id 로. 없으면 version 의 기본 방언으로 읽은 것이다. */
    record ReadDialects(Map<Long, String> expressions, Map<Long, String> joins) {

        static ReadDialects none() {
            return new ReadDialects(Map.of(), Map.of());
        }

        String expression(Long expressionId) {
            return expressions.get(expressionId);
        }

        String join(Long joinId) {
            return joins.get(joinId);
        }
    }

    private static void putDialect(Map<Long, String> readIn, Long id, String dialect) {
        if (id != null && dialect != null) readIn.put(id, dialect);
    }

    /**
     * @param tableKeys 그 semantic table 의 이름과 물리 테이블 이름 — 인용은 어느 쪽으로도 쓸 수 있어 COLUMN rename 이
     *                  둘 다 본다
     * @param otherOwners {@code oldName} 을 가진 다른 semantic table 들의 이름과 물리 테이블 이름 — COLUMN rename 에서만 찬다
     */
    record RenameCascadeImpact(
            Long versionId,
            RenameKind kind,
            String tableKey,
            String oldName,
            List<SemanticExpression> dependentExpressions,
            List<SemanticJoin> dependentJoins,
            List<String> tableKeys,
            List<String> otherOwners,
            CitingDescriptions citingDescriptions,
            Unanalyzed unanalyzed,
            ReadDialects readIn) {

        RenameCascadeImpact(Long versionId, RenameKind kind, String tableKey, String oldName,
                            List<SemanticExpression> dependentExpressions, List<SemanticJoin> dependentJoins,
                            List<String> tableKeys, CitingDescriptions citingDescriptions) {
            this(versionId, kind, tableKey, oldName, dependentExpressions, dependentJoins, tableKeys,
                    List.of(), citingDescriptions, Unanalyzed.none(), ReadDialects.none());
        }

        RenameCascadeImpact(Long versionId, RenameKind kind, String tableKey, String oldName,
                            List<SemanticExpression> dependentExpressions, List<SemanticJoin> dependentJoins) {
            this(versionId, kind, tableKey, oldName, dependentExpressions, dependentJoins,
                    tableKey == null ? List.of() : List.of(tableKey), CitingDescriptions.none());
        }

        public static RenameCascadeImpact empty(Long versionId) {
            return new RenameCascadeImpact(versionId, RenameKind.COLUMN, null, null,
                    List.of(), List.of());
        }

        boolean isEmpty() {
            return dependentExpressions.isEmpty() && dependentJoins.isEmpty() && citingDescriptions.isEmpty()
                    && unanalyzed.isEmpty();
        }
    }

    // ========== Description citations ==========

    /** 어떤 테이블·컬럼을 {@code [[...]]} 로 인용한 설명들 — 설명이 붙은 자리별로. */
    record CitingDescriptions(
            List<SemanticTable> semanticTables,
            List<SemanticColumn> semanticColumns,
            List<SemanticExpression> expressions,
            List<SemanticJoin> joins,
            List<CustomContextCitations.Item> contexts) {

        static CitingDescriptions none() {
            return new CitingDescriptions(List.of(), List.of(), List.of(), List.of(), List.of());
        }

        boolean isEmpty() {
            return semanticTables.isEmpty() && semanticColumns.isEmpty() && expressions.isEmpty() && joins.isEmpty()
                    && contexts.isEmpty();
        }

        // cascade 가 지울 dependent 의 주석은 그것과 함께 사라진다 — 남는 설명으로 세면 같은 식이 지울 목록과
        // 남는 목록에 함께 오른다.
        CitingDescriptions without(List<SemanticExpression> deletedExpressions, List<SemanticJoin> deletedJoins) {
            Set<Long> expressionIds = new HashSet<>();
            for (SemanticExpression e : deletedExpressions) expressionIds.add(e.getExpressionId());
            Set<Long> joinIds = new HashSet<>();
            for (SemanticJoin j : deletedJoins) joinIds.add(j.getJoinId());
            return new CitingDescriptions(semanticTables, semanticColumns,
                    expressions.stream().filter(e -> !expressionIds.contains(e.getExpressionId())).toList(),
                    joins.stream().filter(j -> !joinIds.contains(j.getJoinId())).toList(),
                    contexts);
        }
    }

    /**
     * version 안의 모든 설명(테이블·컬럼·expression·join) 중 {@code cites} 를 만족하는 것.
     * {@code skipTableIds}·{@code skipColumnIds} 의 자기 설명은 뺀다 — 함께 사라지는 것들이다.
     */
    CitingDescriptions findCitingDescriptions(Long versionId, Predicate<String> cites,
                                              Set<Long> skipTableIds, Set<Long> skipColumnIds) {
        List<SemanticTable> semanticTables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        List<SemanticTable> citingTables = semanticTables.stream()
                .filter(m -> !skipTableIds.contains(m.getTableId()))
                .filter(m -> cites.test(m.getDescription()))
                .toList();

        List<Long> tableIds = semanticTables.stream().map(SemanticTable::getTableId).toList();
        List<SemanticColumn> semanticColumns = tableIds.isEmpty()
                ? List.of()
                : TableScopedQueries.columns(columnRepository, versionId, tableIds);
        if (!semanticColumns.isEmpty()) columnDescriptionHelper.populate(semanticColumns);
        List<SemanticColumn> citingColumns = semanticColumns.stream()
                .filter(e -> !skipColumnIds.contains(e.getColumnId()))
                .filter(e -> cites.test(e.getDescription()))
                .toList();

        List<SemanticExpression> expressions = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        List<SemanticExpression> citingExpressions = expressions.stream()
                .filter(e -> cites.test(ExprComments.text(e.getExpr())))
                .toList();

        List<SemanticJoin> citingJoins = joinRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                .filter(j -> cites.test(ExprComments.text(j.getExpr())))
                .toList();

        List<CustomContextCitations.Item> citingContexts = customContextCitations.universeItems(versionId).stream()
                .filter(c -> cites.test(c.body()))
                .toList();

        return new CitingDescriptions(citingTables, citingColumns, citingExpressions, citingJoins, citingContexts);
    }

    private void rewriteCitingDescriptions(CitingDescriptions citing, UnaryOperator<String> rewrite) {
        if (citing == null || citing.isEmpty()) return;
        for (SemanticTable m : citing.semanticTables()) {
            String next = rewrite.apply(m.getDescription());
            if (next != null && !next.equals(m.getDescription())) m.update(null, next, null, null, null);
        }
        if (!citing.semanticTables().isEmpty()) tableRepository.saveAll(citing.semanticTables());

        for (SemanticColumn e : citing.semanticColumns()) {
            String next = rewrite.apply(e.getDescription());
            if (next == null || next.equals(e.getDescription())) continue;
            e.setDescription(next);
            columnDescriptionHelper.write(e.getVersionId(), e.getColumnId(), next);
        }

        // 설명은 expr 안 주석이라 SQL 을 고친 같은 행과 겹칠 수 있다 — 방금 저장한 값을 다시 읽어 그 위에 고친다.
        for (SemanticExpression cited : citing.expressions()) {
            expressionRepository.findById(new SemanticExpression.PK(cited.getExpressionId(), cited.getVersionId()))
                    .ifPresent(e -> {
                        String next = ExprComments.rewriteComments(e.getExpr(), rewrite);
                        if (next != null && !next.equals(e.getExpr())) {
                            e.setExpr(next);
                            expressionRepository.save(e);
                        }
                    });
        }

        for (CustomContextCitations.Item cited : citing.contexts()) {
            String next = rewrite.apply(cited.body());
            if (next != null && !next.equals(cited.body()) && !next.isBlank()) {
                customContextCitations.save(cited, next);
            }
        }

        for (SemanticJoin cited : citing.joins()) {
            joinRepository.findById(new SemanticJoin.PK(cited.getJoinId(), cited.getVersionId()))
                    .ifPresent(j -> {
                        String next = ExprComments.rewriteComments(j.getExpr(), rewrite);
                        if (next != null && !next.equals(j.getExpr())) {
                            j.setExpr(next);
                            joinRepository.save(j);
                        }
                    });
        }
    }

    // 물리 tableName 은 그것이 이 semantic table 로 풀릴 때만 키다 — 다른 schema 의 동명 테이블과 나눠 가진 이름으로
    // 인용을 찾으면 그 테이블 컬럼의 인용까지 고쳐 쓴다.
    private static List<String> tableKeys(SemanticTable semanticTable, TableIndex semanticTables) {
        List<String> keys = new ArrayList<>();
        if (semanticTable == null) return keys;
        if (semanticTable.getName() != null && !semanticTable.getName().isBlank()) keys.add(semanticTable.getName());
        if (semanticTable.getTableName() != null && !semanticTable.getTableName().isBlank()
                && semanticTables.refersTo(semanticTable.getTableName(), semanticTable)) {
            keys.add(semanticTable.getTableName());
        }
        return keys;
    }

    // ========== Reference cache supporting types ==========

    // 분석이 실패한 항목도 get 은 빈 references 를 돌려준다(reference count 는 그대로 센다) — 그것이 "참조 없음" 이 아니라
    // "모름" 인지는 unanalyzed 로만 안다.
    static final class JoinReferenceCache {
        private final Map<Long, ExprReferences> byJoinId;
        private final Set<Long> unanalyzed;
        private final Map<Long, String> readIn;

        JoinReferenceCache(Map<Long, ExprReferences> byJoinId) {
            this(byJoinId, Set.of());
        }

        JoinReferenceCache(Map<Long, ExprReferences> byJoinId, Set<Long> unanalyzed) {
            this(byJoinId, unanalyzed, Map.of());
        }

        JoinReferenceCache(Map<Long, ExprReferences> byJoinId, Set<Long> unanalyzed, Map<Long, String> readIn) {
            this.byJoinId = byJoinId;
            this.unanalyzed = unanalyzed;
            this.readIn = readIn;
        }

        /** 그 조각을 읽은 방언. 모르면 null. */
        String dialect(Long id) {
            return readIn.get(id);
        }

        public ExprReferences get(Long joinId) {
            return byJoinId.get(joinId);
        }

        boolean unanalyzed(Long joinId) {
            return unanalyzed.contains(joinId);
        }
    }

    static final class ExpressionReferenceCache {
        private final Map<Long, ExprReferences> byExpressionId;
        private final Set<Long> unanalyzed;
        private final Map<Long, String> readIn;

        ExpressionReferenceCache(Map<Long, ExprReferences> byExpressionId) {
            this(byExpressionId, Set.of());
        }

        ExpressionReferenceCache(Map<Long, ExprReferences> byExpressionId, Set<Long> unanalyzed) {
            this(byExpressionId, unanalyzed, Map.of());
        }

        ExpressionReferenceCache(Map<Long, ExprReferences> byExpressionId, Set<Long> unanalyzed,
                                 Map<Long, String> readIn) {
            this.byExpressionId = byExpressionId;
            this.unanalyzed = unanalyzed;
            this.readIn = readIn;
        }

        /** 그 조각을 읽은 방언. 모르면 null. */
        String dialect(Long id) {
            return readIn.get(id);
        }

        public ExprReferences get(Long expressionId) {
            return byExpressionId.get(expressionId);
        }

        boolean unanalyzed(Long expressionId) {
            return unanalyzed.contains(expressionId);
        }
    }

    public static final class EvalCaseReferenceCache {
        private final Map<Integer, ExprReferences> byEvalCaseId;
        private final Set<Integer> unanalyzed;

        EvalCaseReferenceCache(Map<Integer, ExprReferences> byEvalCaseId) {
            this(byEvalCaseId, Set.of());
        }

        EvalCaseReferenceCache(Map<Integer, ExprReferences> byEvalCaseId, Set<Integer> unanalyzed) {
            this.byEvalCaseId = byEvalCaseId;
            this.unanalyzed = unanalyzed;
        }

        public ExprReferences get(Integer evalCaseId) {
            return byEvalCaseId.get(evalCaseId);
        }

        boolean anyUnanalyzed() {
            return !unanalyzed.isEmpty();
        }
    }

}
