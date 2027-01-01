package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier.Evidence;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 결과 컬럼에서 columnHint 를 판정해 reverse 라벨링을 적용한다.
 *          `ReverseCodeMappingApplier` 는 pred(ExecuteSqlHandler)·gold(EvalComparisonService) 공용
 *          역매핑 구현으로, 두 경로가 동일 label 공간에서 비교되도록 보장한다:
 *          (1) **직접 컬럼명 매칭 code→label 변환** — selectAliasTrace 없이 결과 컬럼명이 columnHint
 *              (=DB 컬럼명)와 일치하면 code 를 label 로 in-place 변환 (gold 의 raw 컬럼 SELECT 케이스),
 *          (2) **이미 label 이면 no-op** (reverse map 은 code→name 사전이라 label 은 key 가 아님 —
 *              gold 가 code/label 어느 쪽으로 작성됐든 적용 안전),
 *          (3) **등록 Code Mapping 없음(empty reverseMap) → no-op**,
 *          (4) **빈 rows → no-op, versionId null → 거절** — null 을 "Code Mapping 없음" 으로 접으면 Version 을
 *              풀지 않은 호출자의 결과가 라벨 없이 코드로 나간다. 요청자 신원은
 *              적용 여부를 정하지 않는다: 신원이 비어도 versionId 가 있으면 라벨을 단다(forward 는 신원 없이
 *              걸리므로, 신원으로 거르면 같은 요청에서 코드로 바꾼 값이 코드로 나간다),
 *          (5) **alias 코드 컬럼은 WHERE 절 구성과 무관하게 매핑** — 매칭 공간은 등록 코드 컬럼 전체이고
 *              판정은 결과 컬럼(헤더 + selectAliasTrace)이 한다 (2026-07-16 회귀 — 아래 테스트 주석),
 *          (6) **로드 실패는 삼키지 않는다** — reverse map 로드가 실패하면 no-op 이 아니라 예외로
 *              전파한다 (no-op 이면 코드값이 라벨 없이 그대로 사용자에게 나간다).
 *          본 테스트가 깨지면 eval 에서 gold(code) vs pred(label) 값 불일치로 false-fail 이 재발한다.
 *          (CLAUDE.md `Testing > Test purpose` — 행은 {@link SqlResult} positional 이고
 *          {@code apply}/{@code BatchMapper.apply} 가 매핑된 컬럼 인덱스 집합을 반환해 헤더 VARCHAR
 *          re-type 대상을 알린다.)
 *
 * Rule: CM-C15, CM-I7, CM-C1
 */
@ExtendWith(MockitoExtension.class)
class ReverseCodeMappingApplierTest {

    private static final String USER_ID = "user-001";
    private static final Long VERSION_ID = 100L;

    // gold: SELECT gender, COUNT(*) cnt ... GROUP BY gender — code 컬럼 + 집계 컬럼.
    private static final List<ColumnHeader> GENDER_CNT_COLS = List.of(
            new ColumnHeader("gender", ColumnType.VARCHAR),
            new ColumnHeader("cnt", ColumnType.VARCHAR));

    @Mock
    private CodeMappingService codeMappingService;

    @Mock
    private JoinAdjacencyIndexLoader joinAdjacencyIndexLoader;

    private ReverseCodeMappingApplier applier;

    @BeforeEach
    void setUp() {
        // 실제 CodeMappingLoader 를 감싸 conversion 까지 behavior-level 로 검증 (mock 은 데이터 소스만).
        applier = new ReverseCodeMappingApplier(new CodeMappingLoader(codeMappingService), joinAdjacencyIndexLoader);
    }

    private static Map<String, Map<String, String>> genderReverseMap() {
        Map<String, String> genderCodes = new LinkedHashMap<>();
        genderCodes.put("01", "남성");
        genderCodes.put("02", "여성");
        Map<String, Map<String, String>> reverseMap = new LinkedHashMap<>();
        reverseMap.put("gender", genderCodes);
        return reverseMap;
    }

    /** 헤더 + positional 행(가변 리스트)으로 캐리어 구성 — apply 가 셀을 in-place 변형. */
    private static SqlResult sqlResult(List<ColumnHeader> cols, Object[]... rows) {
        return new SqlResult(cols, new ArrayList<>(Arrays.asList(rows)));
    }

    @Test
    void directColumnMatch_convertsCodeToLabel() {
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID))
                .thenReturn(genderReverseMap());
        // gold SQL: SELECT gender, COUNT(*) cnt ... GROUP BY gender — raw 코드 컬럼.
        SqlResult rows = sqlResult(GENDER_CNT_COLS,
                new Object[]{"01", "10"},
                new Object[]{"02", "5"});

        // gold 는 forward 미경유 → selectAliasTrace 없음(결과 컬럼명 직접 매칭만).
        Set<Integer> mapped = applier.apply(USER_ID, VERSION_ID, Evidence.NONE, rows);

        assertThat(rows.value(rows.rows().get(0), "gender")).isEqualTo("남성");
        assertThat(rows.value(rows.rows().get(1), "gender")).isEqualTo("여성");
        // 비-코드 컬럼은 불변.
        assertThat(rows.value(rows.rows().get(0), "cnt")).isEqualTo("10");
        // gender(인덱스 0) 가 실제 매핑됨 → 헤더 VARCHAR re-type 대상.
        assertThat(mapped).containsExactly(0);
    }

    @Test
    void alreadyLabelValue_isNoOp() {
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID))
                .thenReturn(genderReverseMap());
        SqlResult rows = sqlResult(GENDER_CNT_COLS, new Object[]{"남성", "10"});

        Set<Integer> mapped = applier.apply(USER_ID, VERSION_ID, Evidence.NONE, rows);

        // '남성' 은 reverse map 의 key(code) 가 아니므로 그대로 유지.
        assertThat(rows.value(rows.rows().get(0), "gender")).isEqualTo("남성");
        assertThat(mapped).isEmpty();
    }

    @Test
    void emptyReverseMap_isNoOp() {
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID))
                .thenReturn(new LinkedHashMap<>());
        SqlResult rows = sqlResult(GENDER_CNT_COLS, new Object[]{"01", "10"});

        Set<Integer> mapped = applier.apply(USER_ID, VERSION_ID, Evidence.NONE, rows);

        assertThat(rows.value(rows.rows().get(0), "gender")).isEqualTo("01");
        assertThat(mapped).isEmpty();
    }

    @Test
    void nullVersionId_isRefused() {
        SqlResult rows = sqlResult(GENDER_CNT_COLS, new Object[]{"01", "10"});

        assertThatThrownBy(() -> applier.apply(USER_ID, null, Evidence.NONE, rows))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> applier.newBatchMapper(USER_ID, null, Evidence.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> applier.dictionaries(USER_ID, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(rows.value(rows.rows().get(0), "gender")).isEqualTo("01");
    }

    @Test
    void nullUserId_stillLabelsByVersionId() {
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID))
                .thenReturn(genderReverseMap());
        SqlResult rows = sqlResult(GENDER_CNT_COLS, new Object[]{"01", "10"});

        Set<Integer> mapped = applier.apply(null, VERSION_ID, Evidence.NONE, rows);

        assertThat(rows.value(rows.rows().get(0), "gender")).isEqualTo("남성");
        assertThat(mapped).containsExactly(0);
        assertThat(applier.dictionaries(null, VERSION_ID)).containsExactly(Map.of("01", "남성", "02", "여성"));
    }

    @Test
    void emptyRows_isNoOp() {
        SqlResult rows = sqlResult(GENDER_CNT_COLS);

        Set<Integer> mapped = applier.apply(USER_ID, VERSION_ID, Evidence.NONE, rows);

        assertThat(rows.rows()).isEmpty();
        assertThat(mapped).isEmpty();
    }

    /**
     * 2026-07-16 회귀: WHERE 에 코드 컬럼 술어(`acct_dv = '02'`)가 있으면 forward 가 매칭한 columnHint
     * 로 reverse 매칭 공간이 {acct_dv} 로 좁혀져 `bank_cd`(alias `bank_nm`) 역매핑이 통째로 누락됐다.
     * WHERE 절 구성은 SELECT 결과 컬럼 구성과 무관하므로 매칭 공간을 좁히지 않는다 — 판정은
     * 결과 컬럼(헤더 + selectAliasTrace)이 한다.
     */
    @Test
    void aliasedCodeColumn_isMapped_regardlessOfWhereClauseColumns() {
        Map<String, String> acctDvCodes = new LinkedHashMap<>();
        acctDvCodes.put("02", "정기예금");
        Map<String, String> bankCodes = new LinkedHashMap<>();
        bankCodes.put("004528", "카카오뱅크");
        Map<String, Map<String, String>> reverseMap = new LinkedHashMap<>();
        reverseMap.put("acct_dv", acctDvCodes);
        reverseMap.put("bank_cd", bankCodes);
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID)).thenReturn(reverseMap);

        // SELECT acct_dv AS acct_cls, bank_cd AS bank_nm ... WHERE acct_dv = '02' — 두 컬럼 모두 alias.
        List<ColumnHeader> cols = List.of(
                new ColumnHeader("acct_cls", ColumnType.VARCHAR),
                new ColumnHeader("bank_nm", ColumnType.VARCHAR));
        SqlResult rows = sqlResult(cols, new Object[]{"02", "004528"});
        Map<String, String> aliasTrace = Map.of("acct_cls", "acct_dv", "bank_nm", "bank_cd");

        Set<Integer> mapped = applier.apply(USER_ID, VERSION_ID, new Evidence(aliasTrace, null, null), rows);

        // forward 가 WHERE 에서 acct_dv 만 건드렸더라도 bank_nm 이 라벨로 변환돼야 한다.
        assertThat(rows.value(rows.rows().get(0), "bank_nm")).isEqualTo("카카오뱅크");
        assertThat(rows.value(rows.rows().get(0), "acct_cls")).isEqualTo("정기예금");
        assertThat(mapped).containsExactlyInAnyOrder(0, 1);
    }

    /**
     * 2026-10-29 (#2543 케이스 57): gold 는 CTE 를 별칭으로 불렀고(`FROM lvl1 l`) pred 는 컬럼을 바로 냈다. 같은
     * 코드값인데 gold 만 이름으로 바뀌지 않아 채점이 갈렸다 — 실제 되짚기를 태워 두 모양이 같은 라벨이 되는지 본다.
     */
    @Test
    void aliasedCteReference_labelsLikeTheDirectColumn() {
        Map<String, String> branchCodes = new LinkedHashMap<>();
        branchCodes.put("00002", "대전");
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID))
                .thenReturn(Map.of("branch_cd", branchCodes));
        String gold = "WITH lvl1 AS (SELECT A.BRANCH_CD AS GRP_VAL FROM TB_SALES A) "
                + "SELECT L.GRP_VAL AS 값 FROM lvl1 L";
        String pred = "SELECT A.BRANCH_CD AS 값 FROM TB_SALES A";

        for (String sql : List.of(gold, pred)) {
            SqlResult rows = sqlResult(List.of(new ColumnHeader("값", ColumnType.VARCHAR)), new Object[]{"00002"});

            applier.apply(USER_ID, VERSION_ID, new Evidence(
                    SelectAliasTrace.extract(SqlAst.parseOne(sql, Dialect.of("oracle"))), null, null), rows);

            assertThat(rows.value(rows.rows().get(0), "값")).as(sql).isEqualTo("대전");
        }
    }

    /**
     * 2026-10-29 (#2543 케이스 19·31): 한쪽이 searched CASE 면 그쪽만 코드값으로 남아 채점이 갈렸다. 분석을 실제로
     * 태워 CASE 가 맨 컬럼과 같은 라벨이 되는지, 사전에 없는 갈래 상수는 그대로인지, 상수 결과 컬럼은 WHERE 가 같은
     * 상수를 걸어도 코드값으로 남는지 본다.
     */
    @Test
    void searchedCase_labelsLikeTheDirectColumn_butAConstantStaysACode() {
        Map<String, String> storeCodes = new LinkedHashMap<>();
        storeCodes.put("00001", "서울");
        Map<String, String> branchCodes = new LinkedHashMap<>();
        branchCodes.put("00001", "서울");
        Map<String, Map<String, String>> reverseMap = new LinkedHashMap<>();
        reverseMap.put("store_cd", storeCodes);
        reverseMap.put("branch_cd", branchCodes);
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID)).thenReturn(reverseMap);

        assertThat(relabel("SELECT A.STORE_CD AS 매장코드 FROM TB_SALES A WHERE A.STORE_CD = '00001'",
                "매장코드", "00001")).isEqualTo("서울");
        assertThat(relabel("SELECT '00001' AS 매장코드 FROM TB_SALES A WHERE A.STORE_CD = '00001'",
                "매장코드", "00001")).isEqualTo("00001");

        String searched = "SELECT CASE WHEN A.ONLINE_YN = 'Y' THEN '4' ELSE A.BRANCH_CD END AS 지점코드 "
                + "FROM TB_ORDER A";
        assertThat(relabel("SELECT A.BRANCH_CD AS 지점코드 FROM TB_ORDER A", "지점코드", "00001"))
                .isEqualTo("서울");
        assertThat(relabel(searched, "지점코드", "00001")).isEqualTo("서울");
        assertThat(relabel(searched, "지점코드", "4")).isEqualTo("4");
    }

    private Object relabel(String sql, String header, Object cell) {
        SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(sql, "oracle", null, false);
        SqlResult rows = sqlResult(List.of(new ColumnHeader(header, ColumnType.VARCHAR)), new Object[]{cell});
        applier.apply(USER_ID, VERSION_ID, new Evidence(analysis.selectAliasTrace(),
                new SelectAliasTrace.Concatenations(analysis.selectConcatenations(), analysis.columnEqualities(),
                        analysis.codeValueTrace()), null), rows);
        return rows.value(rows.rows().get(0), header);
    }

    @Test
    void batchMapper_resolvesOnceAndAppliesToEveryBatch() {
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID))
                .thenReturn(genderReverseMap());
        // streaming spill 경로: 컬럼은 첫 batch 로 1회 resolve 후 이후 batch 에 동일 적용.
        ReverseCodeMappingApplier.BatchMapper mapper =
                applier.newBatchMapper(USER_ID, VERSION_ID, Evidence.NONE);
        assertThat(mapper).isNotNull();

        List<Object[]> batch1 = new ArrayList<>(List.<Object[]>of(new Object[]{"01", "10"}));
        List<Object[]> batch2 = new ArrayList<>(List.<Object[]>of(new Object[]{"02", "5"}));
        mapper.apply(GENDER_CNT_COLS, batch1);
        mapper.apply(GENDER_CNT_COLS, batch2);

        // gender 는 인덱스 0.
        assertThat(batch1.get(0)[0]).isEqualTo("남성");
        assertThat(batch2.get(0)[0]).isEqualTo("여성");
        assertThat(mapper.mappedColumnIndices()).contains(0);
    }

    @Test
    void reverseMapLoadFailure_propagatesInsteadOfNoop() {
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID))
                .thenThrow(new IllegalStateException("ORA-01795: maximum number of expressions in a list is 1000"));
        SqlResult rows = sqlResult(GENDER_CNT_COLS, new Object[]{"01", "10"});

        assertThatThrownBy(() -> applier.apply(USER_ID, VERSION_ID, Evidence.NONE, rows))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ORA-01795");
        // 실패 시 셀은 손대지 않는다 — 코드값이 반쯤 라벨로 바뀐 상태가 새지 않는다.
        assertThat(rows.rows().get(0)[0]).isEqualTo("01");
    }
}
