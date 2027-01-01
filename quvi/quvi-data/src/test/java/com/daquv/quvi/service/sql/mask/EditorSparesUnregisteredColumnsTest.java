package com.daquv.quvi.service.sql.mask;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

/**
 * Purpose: invariant — 물리 표를 보여 주는 SQL 편집기는 문장이 Masking 이 걸린 컬럼을 짚어도, 라인리지로 되짚은 원천이
 * Semantic Layer 에 없는 컬럼은 가리지 않는다. 실테이블 {@code *} 의 헤더는 자기 이름으로 그렇게 판정한다. 되짚지 못한
 * 컬럼은 그대로 통째로 가린다.
 *
 * Rule: DM-O9
 */
class EditorSparesUnregisteredColumnsTest {

    private static final SensitiveMasker.Catalog CATALOG =
            new SensitiveMasker.Catalog(Map.of("ssn", MaskFormat.FULL), Set.of("ssn", "name"));
    private static final String SQL = "SELECT memo, name, UPPER(memo) AS shout FROM member WHERE ssn = '900101'";
    private static final Map<String, String> TRACE = Map.of("memo", "memo", "name", "name");
    private static final List<ColumnHeader> HEADER = List.of(
            new ColumnHeader("memo", ColumnType.VARCHAR),
            new ColumnHeader("name", ColumnType.VARCHAR),
            new ColumnHeader("shout", ColumnType.VARCHAR));

    @Test
    void anEditorRunLeavesATracedUnregisteredColumnUnmasked_andStillMasksWhatItCannotTrace() {
        Map<Integer, MaskFormat> plan = SensitiveMasker.newBatchMasker(CATALOG, SQL, TRACE)
                .sparingUnregistered(false).columnPlan(HEADER);

        assertThat(plan).containsOnlyKeys(2);
    }

    @Test
    void theConversationsVerdictStillMasksATracedUnregisteredColumn() {
        Map<Integer, MaskFormat> plan = SensitiveMasker.newBatchMasker(CATALOG, SQL, TRACE).columnPlan(HEADER);

        assertThat(plan).containsOnlyKeys(0, 2);
    }

    @Test
    void aStarOverAPhysicalTableMasksOnlyTheColumnWithMasking() {
        Map<Integer, MaskFormat> plan = editorPlan("SELECT * FROM member WHERE ssn = '900101'", null,
                header("memo", "name", "ssn"));

        assertThat(plan).containsOnlyKeys(2);
    }

    @Test
    void anUnaliasedExpressionBesideAStarKeepsEveryUntracedHeaderMasked() {
        Map<Integer, MaskFormat> plan = editorPlan("SELECT *, SUBSTR(ssn, 1, 6) FROM member WHERE ssn = '900101'",
                null, header("memo", "ssn", "substr"));

        assertThat(plan).containsOnlyKeys(0, 1, 2);
    }

    @Test
    void aTableFunctionBesideAStarKeepsEveryUntracedHeaderMasked() {
        Map<Integer, MaskFormat> plan = editorPlan("SELECT * FROM member m, upper(m.ssn) AS x WHERE m.ssn = '900101'",
                null, header("memo", "ssn", "x"));

        assertThat(plan).containsOnlyKeys(0, 1, 2);
    }

    @Test
    void aLineageTheAnalysisDidNotProduceIsNotTrusted() {
        Map<Integer, MaskFormat> plan = editorPlan("SELECT *, UPPER(memo) AS shout FROM member WHERE ssn = '900101'",
                Map.of(), header("memo", "shout"));

        assertThat(plan).containsOnlyKeys(0, 1);
    }

    /** {@code trace} 가 null 이면 분석이 그 문장에서 뽑았을 라인리지. */
    private static Map<Integer, MaskFormat> editorPlan(String sql, Map<String, String> trace,
                                                       List<ColumnHeader> header) {
        Expression root = SqlAst.parseOne(sql, Dialect.of("postgres"));
        Map<String, String> lineage = trace != null ? trace : SelectAliasTrace.extractForMasking(root);
        return SensitiveMasker.newBatchMasker(CATALOG, sql, lineage)
                .sparingUnregistered(SelectAliasTrace.leavesOutOnlyStarColumns(root, lineage))
                .columnPlan(header);
    }

    private static List<ColumnHeader> header(String... names) {
        return Arrays.stream(names).map(n -> new ColumnHeader(n, ColumnType.VARCHAR)).toList();
    }
}
