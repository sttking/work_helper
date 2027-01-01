package com.daquv.quvi.service.sql.mask;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.sql.PresentationConfig;
import com.daquv.quvi.service.sql.ResultPresentation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 가린 컬럼의 값은 결과 page 가 적은 글자 그대로도 문장에서 가려진다. agent 는 그 page 를 읽고
 * 답에 옮겨 적으며, Trace 는 그 page 를 LLM 입력으로 남긴다. Oracle NUMBER(scale&lt;0 BigDecimal)와 DATE(Timestamp)는
 * 드라이버가 준 글자와 page 의 글자가 달라, 드라이버 글자만 재료로 삼으면 아무것도 가리지 못한다. page 는 JSON 이라
 * 따옴표·역슬래시·줄바꿈이 든 문자열 값도 escape 된 글자로 적힌다.
 *
 * Rule: DM-I10
 */
class MaskedValueAsThePageWritesItTest {

    private static final String SQL = "SELECT salary, birth_dt FROM emp";
    private static final Map<String, String> TRACE = Map.of("salary", "salary", "birth_dt", "birth_dt");
    private static final List<ColumnHeader> COLUMNS = List.of(
            new ColumnHeader("salary", ColumnType.DECIMAL),
            new ColumnHeader("birth_dt", ColumnType.TIMESTAMP));

    /** Oracle 드라이버가 NUMBER 35000000 과 DATE 1990-05-17 에 돌려주는 꼴. */
    private static Object[] oracleRow() {
        return new Object[]{new BigDecimal("3.5E+7"), Timestamp.valueOf("1990-05-17 00:00:00")};
    }

    private static SensitiveMasker.Catalog catalog() {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("columns", List.of(element("salary"), element("birth_dt")));
        return SensitiveMasker.catalog(Map.of("semantic_tables", List.of(model)));
    }

    private static Map<String, Object> element(String column) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("column", column);
        e.put("mask_level", "HIDE_FROM_EVERYONE");
        e.put("mask_format", "FULL");
        return e;
    }

    private static SqlResult result() {
        return new SqlResult(COLUMNS, new ArrayList<>(List.<Object[]>of(oracleRow())));
    }

    private static String page() {
        return ResultPresentation.renderPage(result(), 0, 1, 1, PresentationConfig.EXEC_SQL);
    }

    @Test
    void thePageAgentReadsIsWrittenInFormsTheDriverDidNotReturn() {
        // 이 테스트가 막는 차이가 정말 있는지 — 없어지면 아래 단언은 잠그는 것이 없다.
        assertThat(page()).contains("35000000", "1990-05-17")
                .doesNotContain("3.5E+7", "00:00:00.0");
    }

    @Test
    void batchMaskerMasksThePageText() {
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(catalog(), SQL, TRACE);
        masker.apply(COLUMNS, List.<Object[]>of(oracleRow()));

        assertThat(SensitiveMasker.redact(page(), masker.maskedValues()))
                .doesNotContain("35000000", "1990-05-17");
    }

    @Test
    void harvestMasksThePageText() {
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(catalog(), SQL, TRACE);
        masker.harvest(COLUMNS, List.<Object[]>of(oracleRow()));

        assertThat(SensitiveMasker.redact(page(), masker.maskedValues()))
                .doesNotContain("35000000", "1990-05-17");
    }

    @Test
    void storedPlanMasksThePageText() {
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(catalog(), SQL, TRACE);
        Map<String, String> values = SensitiveMasker.valuesUnderPlan(result(), masker.columnPlan(COLUMNS));

        assertThat(SensitiveMasker.redact(page(), values))
                .doesNotContain("35000000", "1990-05-17");
    }

    @Test
    void aValueThePageWritesWithJsonEscapesIsMaskedOnThePage() {
        // 여러 줄 메모·따옴표가 든 값은 page(JSON) 에 \n·\"·\\ 로 적혀 DB 글자로는 맞지 않는다.
        String memo = "서울시 \"본관\" 3층\n뒷문\t C:\\docs";
        List<ColumnHeader> columns = List.of(new ColumnHeader("memo", ColumnType.VARCHAR));
        SqlResult memoResult = new SqlResult(columns, new ArrayList<>(List.<Object[]>of(new Object[]{memo})));
        String memoPage = ResultPresentation.renderPage(memoResult, 0, 1, 1, PresentationConfig.EXEC_SQL);
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("columns", List.of(element("memo")));
        SensitiveMasker.Catalog memoCatalog = SensitiveMasker.catalog(Map.of("semantic_tables", List.of(model)));
        String sql = "SELECT memo FROM emp";
        Map<String, String> trace = Map.of("memo", "memo");
        assertThat(memoPage).doesNotContain(memo).contains("3층\\n뒷문");

        SensitiveMasker.BatchMasker applied = SensitiveMasker.newBatchMasker(memoCatalog, sql, trace);
        applied.apply(columns, List.<Object[]>of(new Object[]{memo}));
        SensitiveMasker.BatchMasker harvested = SensitiveMasker.newBatchMasker(memoCatalog, sql, trace);
        harvested.harvest(columns, List.<Object[]>of(new Object[]{memo}));
        Map<String, String> planned = SensitiveMasker.valuesUnderPlan(memoResult,
                SensitiveMasker.newBatchMasker(memoCatalog, sql, trace).columnPlan(columns));

        for (Map<String, String> values : List.of(applied.maskedValues(), harvested.maskedValues(), planned)) {
            assertThat(SensitiveMasker.redact(memoPage, values))
                    .doesNotContain("본관", "뒷문", "docs");
            assertThat(SensitiveMasker.redact(memo, values))
                    .doesNotContain("본관", "뒷문", "docs");
        }
    }

    @Test
    void theDriverTextIsStillMasked() {
        // 문장 SQL 이나 원본 그대로 적힌 기록은 드라이버 글자를 쓴다 — page 글자를 더한다고 그것을 빼면 안 된다.
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(catalog(), SQL, TRACE);
        masker.apply(COLUMNS, List.<Object[]>of(oracleRow()));

        assertThat(SensitiveMasker.redact("3.5E+7 / 1990-05-17 00:00:00.0", masker.maskedValues()))
                .doesNotContain("3.5E+7", "00:00:00.0");
    }
}
