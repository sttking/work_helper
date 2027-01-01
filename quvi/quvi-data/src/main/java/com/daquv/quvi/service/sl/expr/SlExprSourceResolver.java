package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.service.sl.ColumnRef;
import com.daquv.quvi.service.sl.ExprDialect;
import com.daquv.quvi.service.sl.SlAnalyzerContext;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SlValidationService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.entity.SemanticTable;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * expression·join 이 사는 소스를 참조 semantic table 에서 유도한다 — 저장하지 않는다.
 *
 * <p><b>계약</b>: 소스를 가로지르는 {@code expr} 은 저장 시점에 거부되므로({@link SlValidationService})
 * 유도값은 있으면 언제나 하나다. 짚은 semantic table 이 없거나(한정자 없는 식별자만 쓴 문장) 분석이 실패하면
 * {@code null} 이다 — 그 문장은 소스로 가를 수 없고, 부르는 쪽은 그것을 <b>처분하지 않는</b> 근거로 쓴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlExprSourceResolver {

    private final JoinExprAnalyzer joinExprAnalyzer;
    private final ExpressionExprAnalyzer expressionExprAnalyzer;
    private final SlAnalyzerContext slAnalyzerContext;

    public Long sourceOfJoin(Long versionId, String expr, List<SemanticTable> tables) {
        return sourceOf(tables, references(() -> inItsDialect(versionId, tables).read(d -> d == null
                ? joinExprAnalyzer.analyze(versionId, expr)
                : joinExprAnalyzer.analyzeIn(versionId, expr, d, null)).result(), expr));
    }

    public Long sourceOfExpression(Long versionId, String expr, List<SemanticTable> tables) {
        return sourceOf(tables, references(() -> inItsDialect(versionId, tables).read(d -> d == null
                ? expressionExprAnalyzer.analyze(versionId, expr)
                : expressionExprAnalyzer.analyzeIn(versionId, expr, d, null)).result(), expr));
    }

    // 조각은 그것이 읽는 소스의 방언으로 읽는다 — 기본 소스의 방언으로 읽으면 다른 소스의 조각은 읽히지 않거나 낱말을 컬럼으로 센다.
    private ExprDialect inItsDialect(Long versionId, List<SemanticTable> tables) {
        return ExprDialect.of(slAnalyzerContext, versionId, SemanticIdentityHelper.tableIndex(tables));
    }

    private Long sourceOf(List<SemanticTable> tables, ExprReferences refs) {
        if (refs == null) return null;
        // FROM 없는 조각(`SUM(Orders.amount)`)은 감싼 dummy 만 FROM 에 남아 tables 가 비고, 짚은 semantic table 은
        // 컬럼 한정자에만 있다 — tables 만 보면 흔한 expression 이 모두 소스 없음이 된다.
        Set<String> referenced = new HashSet<>(refs.tables());
        for (ColumnRef column : refs.columns()) {
            if (column.table() != null) referenced.add(column.table());
        }
        Long found = null;
        for (SemanticTable table : tables) {
            if (table.getUniverseSourceId() == null) continue;
            if (!SemanticIdentityHelper.tablesContainsTable(referenced, table)) continue;
            if (found != null && !found.equals(table.getUniverseSourceId())) {
                // 저장 시점 거부를 뚫고 들어온 행(수기 편집·옛 데이터). 가를 근거가 없으므로 모른다고 답한다.
                return null;
            }
            found = table.getUniverseSourceId();
        }
        return found;
    }

    private ExprReferences references(Supplier<AnalyzeSqlResult> analyze, String expr) {
        try {
            return ExprReferences.from(analyze.get());
        } catch (RuntimeException e) {
            log.warn("[sl-import] expr 소스 유도 실패 — expr={}, msg={}", expr, e.getMessage(), e);
            return null;
        }
    }
}
