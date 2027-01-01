package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier.Evidence;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

/**
 * Purpose: incident — 2026-12-02 UNION 결과의 Code Mapping 역매핑이 첫 갈래 컬럼의 코드표로만 라벨을 달았다.
 *          집합 연산의 헤더 이름은 첫 갈래가 정하지만 값은 모든 갈래에서 오므로, 둘째 갈래의 값이 첫 갈래의 코드표로
 *          읽혀 겹치는 코드는 엉뚱한 이름이 되고 겹치지 않는 코드는 코드로 남았다. 집합 연산이 든 문장의 결과에는
 *          역매핑 라벨을 달지 않고, 집합 연산이 없는 문장의 라벨은 그대로다.
 *
 * Rule: CM-I7
 */
@ExtendWith(MockitoExtension.class)
class ReverseCodeMappingSetOperationTest {

    private static final String USER_ID = "user-001";
    private static final Long VERSION_ID = 100L;

    @Mock
    private CodeMappingService codeMappingService;

    @Mock
    private JoinAdjacencyIndexLoader joinAdjacencyIndexLoader;

    private ReverseCodeMappingApplier applier;

    @BeforeEach
    void setUp() {
        applier = new ReverseCodeMappingApplier(new CodeMappingLoader(codeMappingService), joinAdjacencyIndexLoader);
        Map<String, String> orderStatus = new LinkedHashMap<>();
        orderStatus.put("01", "정상");
        orderStatus.put("02", "취소");
        Map<String, Map<String, String>> reverseMap = new LinkedHashMap<>();
        reverseMap.put("st_cd", orderStatus);
        // 집합 연산이면 사전을 읽기 전에 멈출 수 있으므로 쓰이지 않아도 된다.
        lenient().when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID)).thenReturn(reverseMap);
    }

    @Test
    void unionAll_secondBranchValuesDoNotTakeTheFirstBranchDictionary() {
        String sql = "SELECT '매출' AS 구분, st_cd AS cd FROM orders "
                + "UNION ALL SELECT '반품', ret_st_cd FROM returns";

        SqlResult rows = run(sql, List.of("구분", "cd"),
                new Object[]{"매출", "01"}, new Object[]{"반품", "01"}, new Object[]{"반품", "09"});

        assertThat(rows.rows().get(0)[1]).isEqualTo("01");
        assertThat(rows.rows().get(1)[1]).isEqualTo("01");
        assertThat(rows.rows().get(2)[1]).isEqualTo("09");
    }

    @Test
    void intersect_isNotLabeled() {
        String sql = "SELECT st_cd AS cd FROM orders INTERSECT SELECT ret_st_cd FROM returns";

        SqlResult rows = run(sql, List.of("cd"), new Object[]{"01"});

        assertThat(rows.rows().get(0)[0]).isEqualTo("01");
    }

    @Test
    void setOperationInsideADerivedTable_isNotLabeledByTheOuterSelect() {
        String sql = "SELECT cd, COUNT(*) AS n FROM (SELECT st_cd AS cd FROM orders "
                + "UNION ALL SELECT ret_st_cd FROM returns) u GROUP BY cd";

        SqlResult rows = run(sql, List.of("cd", "n"), new Object[]{"01", 3});

        assertThat(rows.rows().get(0)[0]).isEqualTo("01");
    }

    @Test
    void headerNamedLikeACodeColumn_isNotLabeledByNameEither() {
        // 첫 갈래가 상수라 되짚기가 없다 — 이름으로 찾는 길도 집합 연산에서는 닫혀 있어야 한다.
        String sql = "SELECT '매출' AS 구분, 'x' AS st_cd FROM orders "
                + "UNION ALL SELECT '반품', ret_st_cd FROM returns";

        SqlResult rows = run(sql, List.of("구분", "st_cd"), new Object[]{"반품", "01"});

        assertThat(rows.rows().get(0)[1]).isEqualTo("01");
    }

    @Test
    void setOperation_reportsNoMappedColumn() {
        String sql = "SELECT st_cd AS cd FROM orders UNION ALL SELECT ret_st_cd FROM returns";
        SqlResult rows = sqlResult(List.of("cd"), new Object[]{"01"});

        Set<Integer> mapped = applier.apply(USER_ID, VERSION_ID, evidenceOf(sql), rows);

        assertThat(mapped).isEmpty();
    }

    @Test
    void singleSelect_stillLabels() {
        SqlResult rows = run("SELECT st_cd AS cd FROM orders", List.of("cd"),
                new Object[]{"01"}, new Object[]{"02"});

        assertThat(rows.rows().get(0)[0]).isEqualTo("정상");
        assertThat(rows.rows().get(1)[0]).isEqualTo("취소");
    }

    @Test
    void singleSelectWithDerivedTable_stillLabels() {
        SqlResult rows = run("SELECT cd FROM (SELECT st_cd AS cd FROM orders) u", List.of("cd"),
                new Object[]{"01"});

        assertThat(rows.rows().get(0)[0]).isEqualTo("정상");
    }

    private SqlResult run(String sql, List<String> headers, Object[]... cells) {
        SqlResult rows = sqlResult(headers, cells);
        applier.apply(USER_ID, VERSION_ID, evidenceOf(sql), rows);
        return rows;
    }

    private static Evidence evidenceOf(String sql) {
        SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(sql, "oracle", null, false);
        return new Evidence(analysis.selectAliasTrace(),
                new SelectAliasTrace.Concatenations(analysis.selectConcatenations(), analysis.columnEqualities(),
                        analysis.codeValueTrace(), analysis.setOperation()), null);
    }

    private static SqlResult sqlResult(List<String> headers, Object[]... rows) {
        List<ColumnHeader> columns = new ArrayList<>();
        headers.forEach(name -> columns.add(new ColumnHeader(name, ColumnType.VARCHAR)));
        return new SqlResult(columns, new ArrayList<>(List.of(rows)));
    }
}
