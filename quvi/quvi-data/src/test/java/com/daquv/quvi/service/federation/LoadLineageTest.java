package com.daquv.quvi.service.federation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — <b>적재 컬럼은 자기 계보를 갖거나, 값이 변환된 표현이라 계보가 없다.</b>
 *
 * <p>계보는 "이 적재 컬럼이 어느 semantic table 의 어느 물리 컬럼에서 왔나"이고, 집계·window·CASE 처럼 값이
 * 변환된 컬럼에는 <b>없는 것이 정확한 서술</b>이다(집계된 코드값은 더 이상 코드값이 아니다).
 * 이 경계가 풀려 변환 컬럼에도 계보가 붙으면 Code Mapping 이 집계값을 코드로 읽어 엉뚱한 라벨을 씌운다.
 *
 * <p>수명도 같이 잠근다 — 계보는 적재된 temp 와 같이 사라져야 한다. 남으면 이미 없어진 표를 가리키는
 * 사전이 되고, 다음 Workflow 가 같은 이름으로 적재하면 남의 계보를 읽는다.
 *
 * <p>적재명 유도도 여기서 함께 잠근다 — 적재명은 참조 semantic table 이름에서만 나온다.
 *
 * <p>조립 결과의 정책명 판정 재료는 적재 컬럼에서 멈추지 않고 추출의 값 출처로 물리 컬럼까지 간다 — 조립이 이름을 바꾸거나 가공한
 * 정책 컬럼도 그 물리 컬럼으로 판정된다(DM-I8). 출처를 남기지 않은 적재의 컬럼은 이름 그대로다.
 *
 * Rule: FED-A11, FED-C6, FED-I6, FED-I7, FED-I7.1
 */
class LoadLineageTest {

    private static final String WF = "wf-1";

    /** {@code select_alias_trace} 의 모양: 값이 보존된 컬럼만 실린다. */
    private static Map<String, String> traceOf(String... aliasThenColumn) {
        Map<String, String> trace = new LinkedHashMap<>();
        for (int i = 0; i < aliasThenColumn.length; i += 2) {
            trace.put(aliasThenColumn[i], aliasThenColumn[i + 1]);
        }
        return trace;
    }

    @Test
    void plainProjectedColumn_carriesItsOrigin() {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        registry.recordFromAliasTrace(WF, "주문", "주문", traceOf("stat", "STAT_CD"));

        assertThat(registry.originOf(WF, "주문", "stat"))
                .contains(new LoadLineageRegistry.ColumnOrigin("주문", "STAT_CD"));
    }

    /** trace 에 없는 컬럼 = 값이 변환된 표현. 계보를 지어내지 않는다. */
    @Test
    void transformedColumn_hasNoOrigin() {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        registry.recordFromAliasTrace(WF, "주문", "주문", traceOf("stat", "STAT_CD"));

        assertThat(registry.originOf(WF, "주문", "cnt")).isEmpty();
    }

    /** 추출 문장이 적재 계보로 남기는 것 — 실행될 문장의 분석이 주는 그대로다. */
    private static LoadLineageRegistry recordExtraction(String extractionSql) {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        registry.recordExtraction(WF, "주문", "주문",
                SelectAliasTrace.extractLineage(SqlAst.parseOne(extractionSql, Dialect.of("postgres"))),
                Map.of(), null);
        return registry;
    }

    /** simple CASE 의 값은 THEN 갈래다 — 대상 컬럼의 코드로 남기면 조립 결과에 그 컬럼의 라벨이 엉뚱하게 붙는다. */
    @Test
    void simpleCase_hasNoOrigin() {
        LoadLineageRegistry registry = recordExtraction(
                "SELECT CASE stat_cd WHEN '01' THEN '02' ELSE '03' END AS stat_cd, ord_no FROM ord");

        assertThat(registry.originOf(WF, "주문", "stat_cd")).isEmpty();
        assertThat(registry.originOf(WF, "주문", "ord_no"))
                .contains(new LoadLineageRegistry.ColumnOrigin("주문", "ord_no"));
    }

    @Test
    void searchedCase_hasNoOrigin() {
        assertThat(recordExtraction("SELECT CASE WHEN amt > 0 THEN stat_cd END AS stat_cd FROM ord")
                .originOf(WF, "주문", "stat_cd")).isEmpty();
    }

    /** 파생 테이블 안에서 값이 바뀐 컬럼은 바깥에서 같은 이름으로 불려도 실컬럼이 아니다. */
    @Test
    void caseOrAggregateInsideDerivedTable_hasNoOriginOutside() {
        LoadLineageRegistry registry = recordExtraction("WITH s AS ("
                + "SELECT CASE stat_cd WHEN '01' THEN '02' END AS stat_cd, SUM(qty) AS qty FROM ord GROUP BY stat_cd) "
                + "SELECT stat_cd, qty FROM s");

        assertThat(registry.originOf(WF, "주문", "stat_cd")).isEmpty();
        assertThat(registry.originOf(WF, "주문", "qty")).isEmpty();
    }

    /** 집계가 아닌 함수는 코드값을 그대로 지나보낸다 — 계보가 남는다. */
    @Test
    void nonAggregateFunction_keepsOrigin() {
        assertThat(recordExtraction("SELECT COALESCE(o.stat_cd, '00') AS stat FROM ord o")
                .originOf(WF, "주문", "stat"))
                .contains(new LoadLineageRegistry.ColumnOrigin("주문", "stat_cd"));
    }

    @Test
    void lookupIsCaseInsensitive() {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        registry.recordFromAliasTrace(WF, "주문", "주문", traceOf("stat", "STAT_CD"));

        assertThat(registry.originOf(WF, "주문", "STAT")).isPresent();
    }

    /** 소속 표를 모르는 자리(무수식 컬럼)에서 출처가 갈리면 아무거나 고르지 않는다. */
    @Test
    void unqualifiedColumn_ambiguousAcrossLoads_yieldsNothing() {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        registry.recordFromAliasTrace(WF, "주문", "주문", traceOf("code", "ORDER_CD"));
        registry.recordFromAliasTrace(WF, "재고", "재고", traceOf("code", "STOCK_CD"));

        assertThat(registry.originOf(WF, "code")).isEmpty();
    }

    @Test
    void unqualifiedColumn_unambiguous_resolves() {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        registry.recordFromAliasTrace(WF, "주문", "주문", traceOf("code", "ORDER_CD"));
        registry.recordFromAliasTrace(WF, "재고", "재고", traceOf("qty", "QTY"));

        assertThat(registry.originOf(WF, "code"))
                .contains(new LoadLineageRegistry.ColumnOrigin("주문", "ORDER_CD"));
    }

    /** Query Scope 종료 = temp evict. 계보도 같이 사라진다. */
    @Test
    void lineageDiesWithTheLoad() {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        registry.recordFromAliasTrace(WF, "주문", "주문", traceOf("stat", "STAT_CD"));

        registry.clear(WF);

        assertThat(registry.isEmpty(WF)).isTrue();
        assertThat(registry.originOf(WF, "주문", "stat")).isEmpty();
    }

    @Test
    void otherWorkflowsAreNotVisible() {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        registry.recordFromAliasTrace(WF, "주문", "주문", traceOf("stat", "STAT_CD"));

        assertThat(registry.originOf("wf-2", "주문", "stat")).isEmpty();
    }

    // ── 적재명 ────────────────────────────────────────────────────────────────

    @Test
    void loadNameComesFromTheTableName() {
        assertThat(LoadName.derive("주문", Set.of(), Set.of())).isEqualTo("federation_주문");
    }

    /** 적재명은 의미 모델 이름과 겹치지 않는다 — 겹치면 같은 문장이 재추출로도 조립으로도 읽힌다. */
    @Test
    void loadNameNeverCollidesWithTheTableItCameFrom() {
        assertThat(LoadName.derive("주문", Set.of(), Set.of("주문"))).isEqualTo("federation_주문");
    }

    /** 모델 논리명이든 물리 테이블명이든, 이미 쓰이는 이름이면 적재명이 비켜난다. */
    @Test
    void aTableAlreadyLivingInTheLoadNamespace_pushesTheLoadNameAside() {
        assertThat(LoadName.derive("주문", Set.of(), Set.of("federation_주문")))
                .isEqualTo("federation_주문_2");
        assertThat(LoadName.derive("주문", Set.of(), Set.of("FEDERATION_주문")))
                .isEqualTo("federation_주문_2");
    }

    /** 같은 semantic table 을 두 번 추출한 경우에만 순번이 붙는다. */
    @Test
    void secondLoadOfTheSameTable_getsASequence() {
        assertThat(LoadName.derive("주문", Set.of("federation_주문"), Set.of()))
                .isEqualTo("federation_주문_2");
        assertThat(LoadName.derive("주문", Set.of("federation_주문", "federation_주문_2"), Set.of()))
                .isEqualTo("federation_주문_3");
    }

    @Test
    void identifierUnsafeCharactersAreNormalized() {
        assertThat(LoadName.derive("월별 매출(합계)", Set.of(), Set.of()))
                .isEqualTo("federation_월별_매출_합계_");
    }

    @Test
    void leadingDigitIsMadeUsableWithoutQuoting() {
        assertThat(LoadName.derive("2024매출", Set.of(), Set.of())).isEqualTo("federation_2024매출");
    }

    @Test
    void assemblyValueSources_traceThroughTheExtractionToPhysicalColumns() {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        // 추출: 적재 컬럼 nm 은 CUST.CUST_NM 에서, ph 는 NVL(CUST.TEL_NO,'-') 에서 온다.
        registry.recordValueSources(WF, "고객", Map.of("nm", List.of("CUST.CUST_NM"), "ph", List.of("CUST.TEL_NO")));

        // 조립: SELECT nm || '님' AS who, ph AS contact, calc FROM 고객, 계산표
        Map<String, List<String>> physical = registry.toValueSources(WF,
                Map.of("who", List.of("고객.nm"), "contact", List.of("ph"), "calc", List.of("계산표.x")),
                Set.of("고객", "계산표"));

        assertThat(physical.get("who")).containsExactly("CUST.CUST_NM");
        assertThat(physical.get("contact")).containsExactly("CUST.TEL_NO");
        assertThat(physical.get("calc")).as("출처를 남기지 않은 적재의 컬럼은 이름 그대로").containsExactly("계산표.x");
    }

    @Test
    void assemblyValueSources_areForgottenWithTheLoad() {
        LoadLineageRegistry registry = new LoadLineageRegistry();
        registry.recordValueSources(WF, "고객", Map.of("nm", List.of("CUST.CUST_NM")));
        registry.forget(WF, "고객");

        assertThat(registry.toValueSources(WF, Map.of("who", List.of("고객.nm")), Set.of("고객")).get("who"))
                .containsExactly("고객.nm");
    }
}
