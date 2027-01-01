package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.entity.SemanticTable;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Join 이 닿는 Semantic Table. join 은 양끝을 저장하지 않아 expr 의 references 로 읽는다 — merge 확장과 Semantic Table
 * Owner 요건이 한 Join 에 대해 같은 끝점을 보도록 해석은 여기 하나다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SlJoinEndpoints {

    private final JoinExprAnalyzer joinExprAnalyzer;
    private final SlAnalyzerContext slAnalyzerContext;

    /**
     * 계약: 던지지 않는다 — 분석이 실패하면(어떤 예외든) 빈 목록이고, 호출자는 그것을 "끝점을 못 가림"으로 다룬다.
     * {@code tables} 는 그 version 의 Semantic Table 이다. 짚은 이름에 맞는 Semantic Table 이 여럿(다른 schema 의 같은
     * 물리 이름)이면 전부를 준다 — 하나라도 빠지면 그 테이블의 오너 몰래 merge 되고, 그 테이블 없이 join 만 merge 된다.
     */
    public List<SemanticTable> tablesTouchedBy(Long versionId, String expr, Collection<SemanticTable> tables) {
        String body = ExprComments.strip(expr);
        ExprReferences refs;
        try {
            // 조각은 그것이 읽는 소스의 방언으로 읽는다 — 기본 소스의 방언으로는 다른 소스의 조각이 읽히지 않는다.
            ExprDialect dialects =
                    ExprDialect.of(slAnalyzerContext, versionId, SemanticIdentityHelper.tableIndex(tables));
            refs = ExprReferences.from(dialects.read(d -> d == null
                    ? joinExprAnalyzer.analyze(versionId, body)
                    : joinExprAnalyzer.analyzeIn(versionId, body, d, null)).result());
        } catch (RuntimeException e) {
            log.warn("[SlJoinEndpoints] Join 끝점 분석 실패 — versionId={}, expr={}, msg={}", versionId, body, e.getMessage(), e);
            return List.of();
        }
        List<SemanticTable> touched = new ArrayList<>();
        for (SemanticTable table : tables) {
            if (references(refs, table)) {
                touched.add(table);
            }
        }
        return touched;
    }

    private static boolean references(ExprReferences refs, SemanticTable table) {
        if (SemanticIdentityHelper.tablesContainsTable(refs.tables(), table)) {
            return true;
        }
        // ON 절의 바깥 테이블은 FROM 없이 `TABLE.col` 로만 나온다 — 그 한정자는 columns 에만 남는다.
        for (ColumnRef ref : refs.columns()) {
            if (SemanticIdentityHelper.tableMatches(table, ref.table())) {
                return true;
            }
        }
        return false;
    }
}
