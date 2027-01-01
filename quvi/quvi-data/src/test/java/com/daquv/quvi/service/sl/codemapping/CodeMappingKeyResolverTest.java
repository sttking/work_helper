package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.query.ColumnMetadata;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 NL2SQL 요청 안에서 결과 row 역매핑(코드값 → 사용자 라벨)에 쓸
 *          columnHint 결정 — `CodeMappingKeyResolver` 의 3-stage matching contract:
 *          (1) **Stage 1 — direct match (case-insensitive)**: row key 가 codeMappingKeys 에
 *              있으면 stage 2/3 우회. PG lowercase row key + mixed-case 등록 키 케이스 포함,
 *          (2) **Stage 2 — SQL AST trace (SQL 분석 `select_alias_trace`)**: alias 통해
 *              DB column 으로 추적. 한국어 alias / 영문 alias / nested WITH 모두 잠금.
 *              PG outer SELECT lowercase 정규화 + camelCase alias 의 production 케이스
 *              (`reqType` → row key `reqtype`),
 *          (3) **Stage 3 — metadata label fallback**: `ColumnMetadata.label` 로 매칭 (분석
 *              이 채운 camelCase metadata 와 PG lowercase row key 의 case 차이 보정),
 *          (4) **Tracker (codeMappingKeys Set)** 가 매칭 공간을 좁힘 — 등록 안 된 columnHint
 *              은 매칭 X (false-positive 차단),
 *          (5) **원천 우선**: 되짚을 수 있는 컬럼은 원천 컬럼의 사전만 본다 — 이름이 다른 코드
 *              컬럼과 같아도 그 라벨을 빌리지 않는다. 이름(직접·metadata)은 되짚지 못한 컬럼에만 쓴다.
 *          본 invariant 가 깨지면 NL2SQL 결과 row 의 코드값이 한국어 라벨로 안 바뀜 (사용자
 *          입장에서 `04528` 같은 unreadable code 가 보임).
 *
 *          <p>SQL AST trace 는 분석의 `select_alias_trace` 결과를 caller 가 주입 —
 *          본 테스트는 trace 를 직접 구성해 매칭 로직만 검증.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: CM-I7
 */
public class CodeMappingKeyResolverTest {

    @Test
    public void testResolve_NullCodeMappingKeys_ReturnsEmpty() {
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("reqTypeNm"), null, Map.of(), List.of());
        assertThat(result).isEmpty();
    }

    @Test
    public void testResolve_EmptyResultColumns_ReturnsEmpty() {
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of(), Set.of("reqTypeNm"), Map.of(), List.of());
        assertThat(result).isEmpty();
    }

    /**
     * Stage 1: 결과 컬럼명이 columnHint와 정확히 일치하는 케이스.
     */
    @Test
    public void testResolve_DirectMatch_MapsColumnToItself() {
        // SQL: SELECT reqTypeNm, name FROM tbl → trace
        Map<String, String> trace = Map.of("reqtypenm", "reqTypeNm", "name", "name");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("reqTypeNm", "name"),
                Set.of("reqTypeNm"),
                trace,
                List.of());
        assertThat(result).containsEntry("reqTypeNm", "reqTypeNm");
        assertThat(result).doesNotContainKey("name");
    }

    /**
     * Stage 2: SQL AST trace.
     * columnHint가 DB 컬럼명과 같을 때 (`req_type_nm`), alias를 통해 추적된다.
     * Path 1 (LLM이 한글 alias로 재작성한 SQL)에 해당.
     */
    @Test
    public void testResolve_AstTrace_KoreanAlias() {
        // SQL: SELECT req_type_nm AS "요청유형" FROM tbl → trace
        Map<String, String> trace = Map.of("요청유형", "req_type_nm");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("요청유형"),
                Set.of("req_type_nm"),
                trace,
                List.of());
        assertThat(result).containsEntry("요청유형", "req_type_nm");
    }

    /**
     * Stage 2: 일반 영문 alias.
     */
    @Test
    public void testResolve_AstTrace_EnglishAlias() {
        // SQL: SELECT req_type_nm AS rt FROM tbl → trace
        Map<String, String> trace = Map.of("rt", "req_type_nm");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("rt"),
                Set.of("req_type_nm"),
                trace,
                List.of());
        assertThat(result).containsEntry("rt", "req_type_nm");
    }

    /**
     * Stage 3: metadata label로 매칭. trace 에서 못 잡힌 케이스를 가정 (빈 trace 주입).
     */
    @Test
    public void testResolve_MetadataLabelMatch() {
        ColumnMetadata meta = new ColumnMetadata();
        meta.setColumn("req_type_nm");
        meta.setLabel("reqTypeNm");

        // SQL trace 가 비어 있어도 (또는 source 가 codeMappingKeys 에 없어도) metadata fallback.
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("reqTypeNm"),
                Set.of("req_type_nm"),
                Map.of(),
                List.of(meta));
        assertThat(result).containsEntry("reqTypeNm", "req_type_nm");
    }

    /**
     * Tracker가 매칭 공간을 좁히는 케이스. 등록되지 않은 columnHint는 매칭되지 않음.
     */
    @Test
    public void testResolve_TrackerRestrictsMatchSpace() {
        // SQL: SELECT reqTypeNm, bankCd FROM tbl → trace
        Map<String, String> trace = Map.of("reqtypenm", "reqTypeNm", "bankcd", "bankCd");

        // 전체 사전에는 두 columnHint가 있지만 tracker는 하나만 인지
        Map<String, String> resultRestricted = CodeMappingKeyResolver.resolve(
                List.of("reqTypeNm", "bankCd"),
                Set.of("reqTypeNm"),  // tracker에는 reqTypeNm만
                trace,
                List.of());
        assertThat(resultRestricted).containsEntry("reqTypeNm", "reqTypeNm");
        assertThat(resultRestricted).doesNotContainKey("bankCd");

        // 전체 사전 사용 시 둘 다 매칭됨 (fallback 동작 확인)
        Map<String, String> resultAll = CodeMappingKeyResolver.resolve(
                List.of("reqTypeNm", "bankCd"),
                Set.of("reqTypeNm", "bankCd"),
                trace,
                List.of());
        assertThat(resultAll).containsEntry("reqTypeNm", "reqTypeNm");
        assertThat(resultAll).containsEntry("bankCd", "bankCd");
    }

    /**
     * SQL 파싱 실패는 select_alias_trace=null 로 응답 → caller 가 빈 Map 으로 주입.
     * 매칭이 안 될 뿐 예외가 던져지지 않음.
     */
    @Test
    public void testResolve_EmptyTrace_NonFatal() {
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("reqTypeNm"),
                Set.of("req_type_nm"),
                Map.of(),
                List.of());
        // trace 없음 → 직접 매칭/metadata만 시도. metadata 없으면 매칭 없음.
        assertThat(result).isEmpty();
    }

    /**
     * Code Mapping 키가 결과 컬럼에 등장하지 않으면 빈 결과.
     */
    @Test
    public void testResolve_NoMatchingColumn_ReturnsEmpty() {
        // SQL: SELECT name, amount FROM tbl → trace
        Map<String, String> trace = Map.of("name", "name", "amount", "amount");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("name", "amount"),
                Set.of("reqTypeNm"),
                trace,
                List.of());
        assertThat(result).isEmpty();
    }

    /**
     * 직접 매칭이 우선(stage 1). alias가 다르더라도 row 컬럼명이 columnHint와 같으면 즉시 매칭.
     */
    @Test
    public void testResolve_DirectMatchTakesPrecedence() {
        Map<String, String> trace = Map.of("req_type_nm", "req_type_nm");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("req_type_nm"),
                Set.of("req_type_nm"),
                trace,
                List.of());
        assertThat(result).containsEntry("req_type_nm", "req_type_nm");
    }

    /**
     * Production 케이스 — PostgreSQL이 unquoted alias를 lowercase로 정규화한 row key를 매칭.
     * 엔진 변환 SQL이 `req_type AS reqType`로 alias를 부여해도, PG는 `reqType`을 `reqtype`으로 lowercase하고
     * 결과 row의 key가 `reqtype`이 된다.
     * column-anchored 매칭(columnHint = `req_type`) + AST alias trace(분석이 alias 를 lowercase 로
     * 정규화)로 row key `reqtype`이 column `req_type`과 매칭되어야 한다.
     */
    @Test
    public void testResolve_PgLowercaseAlias_ColumnAnchored() {
        // WITH AiViewDgcGiftSumry AS (SELECT req_type AS reqType, SUM(amt) AS TotalSendAmt ...)
        // → trace 는 SUM 제외, reqType lowercase 정규화: {"reqtype": "req_type"}
        Map<String, String> trace = Map.of("reqtype", "req_type");

        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("reqtype", "totalsendamt"),  // PG lowercase row keys
                Set.of("req_type"),                  // column-anchored columnHint
                trace,
                List.of());
        assertThat(result).containsEntry("reqtype", "req_type");
        assertThat(result).doesNotContainKey("totalsendamt"); // SUM() — aggregated, 제외
    }

    /**
     * Stage 1 case-insensitive: row key가 lowercase고 codeMappingKey가 mixed-case일 때 직접 매칭.
     * (columnHint가 reqTypeNm 형태로 등록되어 있고, raw column SELECT의 row key가 reqtypenm일 때)
     */
    @Test
    public void testResolve_Stage1_CaseInsensitiveDirect() {
        // SQL: SELECT reqTypeNm FROM tbl (no alias) → trace
        Map<String, String> trace = Map.of("reqtypenm", "reqTypeNm");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("reqtypenm"),                // PG lowercase row key
                Set.of("reqTypeNm"),                 // mixed-case registered key
                trace,
                List.of());
        assertThat(result).containsEntry("reqtypenm", "reqTypeNm");
    }

    /**
     * Stage 1: 정확히 같은 case일 때는 그대로 매칭. (regression check)
     */
    @Test
    public void testResolve_Stage1_ExactCaseMatch() {
        Map<String, String> trace = Map.of("req_type", "req_type");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("req_type"),
                Set.of("req_type"),
                trace,
                List.of());
        assertThat(result).containsEntry("req_type", "req_type");
    }

    /**
     * Stage 3 case-insensitive: columnMetadata.label과 row key가 case 차이로 다를 때
     * (label="reqTypeNm" vs row key="reqtypenm").
     */
    @Test
    public void testResolve_Stage3_MetadataLabelCaseInsensitive() {
        ColumnMetadata meta = new ColumnMetadata();
        meta.setColumn("req_type_nm");
        meta.setLabel("reqTypeNm");  // 분석이 채운 metadata는 camelCase

        // trace 가 비어 있어 Stage 1/2 모두 실패 → Stage 3 (metadata) 로 fallback
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("reqtypenm"),                // PG lowercase row key
                Set.of("req_type_nm"),               // column-anchored columnHint
                Map.of(),
                List.of(meta));
        assertThat(result).containsEntry("reqtypenm", "req_type_nm");
    }

    /**
     * Stage 2 alias trace + case mismatch: PG lowercase + camelCase alias 조합.
     * 변환 SQL이 한국어 row column을 만들고 PG가 lowercase로 정규화한 케이스.
     */
    @Test
    public void testResolve_Stage2_AliasTraceWithCaseMismatch() {
        // WITH t AS (SELECT req_type_nm AS reqTypeNm FROM tbl) SELECT t.reqTypeNm FROM t
        // → trace 는 outer SELECT 기준 alias lowercase: {"reqtypenm": "req_type_nm"}
        Map<String, String> trace = Map.of("reqtypenm", "req_type_nm");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("reqtypenm"),                // PG lowercase
                Set.of("req_type_nm"),
                trace,
                List.of());
        assertThat(result).containsEntry("reqtypenm", "req_type_nm");
    }

    /**
     * 지점 코드를 계좌구분 이름으로 바꿔 부른 결과 — 이름이 같은 계좌구분 사전이 아니라 원천(지점)의 사전이 정한다.
     */
    @Test
    public void renamedColumn_takesItsSourceColumnsLabels_notTheNamesakes() {
        // SQL: SELECT brn_cd AS acct_dv FROM tbl
        Map<String, String> trace = Map.of("acct_dv", "brn_cd");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("acct_dv"), Set.of("acct_dv", "brn_cd"), trace, List.of());
        assertThat(result).containsEntry("acct_dv", "brn_cd");
    }

    /** 원천에 사전이 없으면 이름이 같은 사전도 빌리지 않는다. */
    @Test
    public void renamedColumn_whoseSourceHasNoMapping_isLeftUnlabeled() {
        Map<String, String> trace = Map.of("acct_dv", "brn_cd");
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("acct_dv"), Set.of("acct_dv"), trace, List.of());
        assertThat(result).isEmpty();
    }

    /** 되짚지 못한 컬럼(파싱 실패 등)만 이름으로 찾는다. */
    @Test
    public void untracedColumn_fallsBackToItsName() {
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("acct_dv"), Set.of("acct_dv", "brn_cd"), Map.of(), List.of());
        assertThat(result).containsEntry("acct_dv", "acct_dv");
    }

    /** 되짚지 못한 조립 결과 컬럼은 계보가 준 출처가 정한다 — 적재 컬럼 이름이 다른 Column Hint 와 같아도 그 사전을 빌리지 않는다. */
    @Test
    public void untracedAssemblyColumn_takesItsLineage_beforeItsName() {
        CodeMappingKeyResolver.LineageHop lineage =
                (loadName, column) -> "acct_dv".equalsIgnoreCase(column) ? "brn_cd" : null;
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("acct_dv"), Set.of("acct_dv", "brn_cd"), Map.of(), List.of(), lineage);
        assertThat(result).containsEntry("acct_dv", "brn_cd");
    }

    /** 계보가 준 출처에 사전이 없으면 이름이 같은 사전도 빌리지 않는다. */
    @Test
    public void untracedAssemblyColumn_whoseLineageHasNoMapping_isLeftUnlabeled() {
        CodeMappingKeyResolver.LineageHop lineage =
                (loadName, column) -> "acct_dv".equalsIgnoreCase(column) ? "brn_cd" : null;
        Map<String, String> result = CodeMappingKeyResolver.resolve(
                List.of("acct_dv"), Set.of("acct_dv"), Map.of(), List.of(), lineage);
        assertThat(result).isEmpty();
    }
}
