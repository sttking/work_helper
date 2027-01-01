package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `CodeMappingLoader` 의 역매핑 (코드 → 한국어 라벨) 적용 시점 정책:
 *          (1) **versionId 필수** (version 결정 단일성):
 *              null versionId → IllegalArgumentException,
 *          (2) **결과 캐리어 mutation**: `applyCodeMapping(SqlResult, reverseMap, resultColToColumnHint)`
 *              가 positional 셀의 코드값을 한국어로 in-place 교체 (헤더 인덱스로 해석),
 *          (3) **알 수 없는 code 는 원본 유지** (silent fail-soft — 미등록 코드값이 NPE 로
 *              깨지지 않고 그대로 사용자에게 표시. 결과 일부 셀만 라벨화돼도 호출 자체는 성공),
 *          (4) **idempotent**: 두 번 적용해도 같은 결과 (이미 라벨화된 값은 reverse map 의 key
 *              가 아니므로 no-op),
 *          (5) **multi-row / multi-column** + **PG lowercase 헤더 매핑** + **한국어 alias
 *              매핑** + **empty resultColToColumnHint → no-op** (CodeMappingKeyResolver 결과
 *              가 비면 라벨화 안 됨, 즉 caller 가 resolver 호출을 안 했거나 매칭 실패한 경우
 *              안전 fallback).
 *          (CLAUDE.md `Testing > Test purpose` — `CodeMappingKeyResolverTest` 의 3-stage
 *          matching 으로 만들어진 `resultColToColumnHint` 를 본 loader 가 캐리어에 적용하는 chain.
 *          행은 {@link SqlResult} positional 로만 읽는다.)
 *
 * Rule: CM-C1, CM-I7
 */
@ExtendWith(MockitoExtension.class)
public class CodeMappingLoaderTest {

    @Mock
    private CodeMappingService codeMappingService;

    @InjectMocks
    private CodeMappingLoader codeMappingLoader;

    private static final Long VERSION_ID = 100L;

    /** 캐리어 헤더 축약 — code-mapping 대상 컬럼은 코드/라벨(문자열)을 싣는다. */
    private static ColumnHeader col(String name) {
        return new ColumnHeader(name, ColumnType.VARCHAR);
    }

    /** 헤더 + positional 행(가변 리스트 — applyCodeMapping 이 셀을 in-place 변형)으로 캐리어 구성. */
    private static SqlResult sqlResult(List<ColumnHeader> cols, Object[]... rows) {
        return new SqlResult(cols, new ArrayList<>(Arrays.asList(rows)));
    }

    @Test
    public void testLoadCodeMapping_NullVersionId_ThrowsIAE() {
        assertThatThrownBy(() -> codeMappingLoader.loadCodeMapping(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("versionId");
        assertThatThrownBy(() -> codeMappingLoader.loadCombined(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("versionId");
    }

    @Test
    public void testLoadCodeMapping_DelegatesToServiceByVersion() {
        Map<String, Map<String, String>> reversedCodeMappings = new HashMap<>();
        Map<String, String> statusMap = new HashMap<>();
        statusMap.put("ACTIVE", "활성");
        statusMap.put("INACTIVE", "비활성");
        reversedCodeMappings.put("status", statusMap);
        when(codeMappingService.loadReversedCodeMappingsByVersion(VERSION_ID)).thenReturn(reversedCodeMappings);

        Map<String, Map<String, String>> result = codeMappingLoader.loadCodeMapping(VERSION_ID);

        assertThat(result).containsKey("status");
        assertThat(result.get("status")).containsEntry("ACTIVE", "활성");
        assertThat(result.get("status")).containsEntry("INACTIVE", "비활성");
    }

    // ==================== 3-param 오버로드: applyCodeMapping(SqlResult, reverseMap, resultColToColumnHint) ====================

    @Test
    public void testApplyCodeMapping_NewOverload_BasicMapping() {
        SqlResult rows = sqlResult(List.of(col("reqTypeNm")), new Object[]{"GI"});

        Map<String, Map<String, String>> reverseMap = new HashMap<>();
        Map<String, String> reqTypeReverse = new HashMap<>();
        reqTypeReverse.put("GI", "개인선물발송");
        reqTypeReverse.put("RP", "대량발송");
        reverseMap.put("reqTypeNm", reqTypeReverse);

        Map<String, String> resultColToColumnHint = new HashMap<>();
        resultColToColumnHint.put("reqTypeNm", "reqTypeNm");

        codeMappingLoader.applyCodeMapping(rows, reverseMap, resultColToColumnHint);

        assertThat(rows.value(rows.rows().get(0), "reqTypeNm")).isEqualTo("개인선물발송");
    }

    @Test
    public void testApplyCodeMapping_NewOverload_KoreanAlias() {
        SqlResult rows = sqlResult(List.of(col("요청유형")), new Object[]{"GI"});

        Map<String, Map<String, String>> reverseMap = new HashMap<>();
        Map<String, String> reqTypeReverse = new HashMap<>();
        reqTypeReverse.put("GI", "개인선물발송");
        reverseMap.put("req_type_nm", reqTypeReverse);

        Map<String, String> resultColToColumnHint = new HashMap<>();
        resultColToColumnHint.put("요청유형", "req_type_nm");

        codeMappingLoader.applyCodeMapping(rows, reverseMap, resultColToColumnHint);

        assertThat(rows.value(rows.rows().get(0), "요청유형")).isEqualTo("개인선물발송");
    }

    @Test
    public void testApplyCodeMapping_NewOverload_LowercaseRowKey() {
        // 헤더 이름이 lowercase 여도 indexOf 가 case-insensitive 로 해석한다.
        SqlResult rows = sqlResult(List.of(col("reqtypenm")), new Object[]{"GI"});

        Map<String, Map<String, String>> reverseMap = new HashMap<>();
        Map<String, String> reqTypeReverse = new HashMap<>();
        reqTypeReverse.put("GI", "개인선물발송");
        reverseMap.put("reqTypeNm", reqTypeReverse);

        Map<String, String> resultColToColumnHint = new HashMap<>();
        resultColToColumnHint.put("reqtypenm", "reqTypeNm");

        codeMappingLoader.applyCodeMapping(rows, reverseMap, resultColToColumnHint);

        assertThat(rows.value(rows.rows().get(0), "reqtypenm")).isEqualTo("개인선물발송");
    }

    @Test
    public void testApplyCodeMapping_NewOverload_UnknownCodeKept() {
        SqlResult rows = sqlResult(List.of(col("reqTypeNm")), new Object[]{"ZZ"});

        Map<String, Map<String, String>> reverseMap = new HashMap<>();
        Map<String, String> reqTypeReverse = new HashMap<>();
        reqTypeReverse.put("GI", "개인선물발송");
        reverseMap.put("reqTypeNm", reqTypeReverse);

        Map<String, String> resultColToColumnHint = new HashMap<>();
        resultColToColumnHint.put("reqTypeNm", "reqTypeNm");

        codeMappingLoader.applyCodeMapping(rows, reverseMap, resultColToColumnHint);

        assertThat(rows.value(rows.rows().get(0), "reqTypeNm")).isEqualTo("ZZ");
    }

    @Test
    public void testApplyCodeMapping_NewOverload_Idempotent() {
        SqlResult rows = sqlResult(List.of(col("reqTypeNm")), new Object[]{"GI"});

        Map<String, Map<String, String>> reverseMap = new HashMap<>();
        Map<String, String> reqTypeReverse = new HashMap<>();
        reqTypeReverse.put("GI", "개인선물발송");
        reverseMap.put("reqTypeNm", reqTypeReverse);

        Map<String, String> resultColToColumnHint = new HashMap<>();
        resultColToColumnHint.put("reqTypeNm", "reqTypeNm");

        codeMappingLoader.applyCodeMapping(rows, reverseMap, resultColToColumnHint);
        codeMappingLoader.applyCodeMapping(rows, reverseMap, resultColToColumnHint);

        assertThat(rows.value(rows.rows().get(0), "reqTypeNm")).isEqualTo("개인선물발송");
    }

    @Test
    public void testApplyCodeMapping_NewOverload_EmptyMappingNoOp() {
        SqlResult rows = sqlResult(List.of(col("reqTypeNm")), new Object[]{"GI"});

        Map<String, Map<String, String>> reverseMap = new HashMap<>();
        Map<String, String> reqTypeReverse = new HashMap<>();
        reqTypeReverse.put("GI", "개인선물발송");
        reverseMap.put("reqTypeNm", reqTypeReverse);

        codeMappingLoader.applyCodeMapping(rows, reverseMap, new HashMap<>());

        assertThat(rows.value(rows.rows().get(0), "reqTypeNm")).isEqualTo("GI");
    }

    @Test
    public void testApplyCodeMapping_NewOverload_MultipleRowsAndColumns() {
        SqlResult rows = sqlResult(
                List.of(col("reqTypeNm"), col("bankCd")),
                new Object[]{"GI", "001"},
                new Object[]{"RP", "002"});

        Map<String, Map<String, String>> reverseMap = new HashMap<>();
        Map<String, String> reqTypeReverse = new HashMap<>();
        reqTypeReverse.put("GI", "개인선물발송");
        reqTypeReverse.put("RP", "대량발송");
        reverseMap.put("reqTypeNm", reqTypeReverse);
        Map<String, String> bankReverse = new HashMap<>();
        bankReverse.put("001", "한국은행");
        bankReverse.put("002", "산업은행");
        reverseMap.put("bankCd", bankReverse);

        Map<String, String> resultColToColumnHint = new HashMap<>();
        resultColToColumnHint.put("reqTypeNm", "reqTypeNm");
        resultColToColumnHint.put("bankCd", "bankCd");

        codeMappingLoader.applyCodeMapping(rows, reverseMap, resultColToColumnHint);

        assertThat(rows.value(rows.rows().get(0), "reqTypeNm")).isEqualTo("개인선물발송");
        assertThat(rows.value(rows.rows().get(0), "bankCd")).isEqualTo("한국은행");
        assertThat(rows.value(rows.rows().get(1), "reqTypeNm")).isEqualTo("대량발송");
        assertThat(rows.value(rows.rows().get(1), "bankCd")).isEqualTo("산업은행");
    }

    /**
     * Purpose: incident — 2026-08-03 federation 역매핑 0건. 결과에 대소문자만 다른 동명 컬럼이
     * 둘 있으면(BigQuery main {@code SHAPE} ⋈ 첨부 표 {@code shape}) 이름으로 인덱스를 되찾던 구현이
     * <b>둘 다 앞선 컬럼</b>으로 접어, main 의 코드값(RB)이 통째로 역매핑에서 빠졌다. 화면엔 코드가
     * 그대로 남고 로그엔 "변환 0건" 만 찍혀 원인이 안 보였다. 헤더를 순회해 컬럼마다 자기 인덱스를
     * 쓰는지 잠근다.
     */
    @Test
    void sameNameDifferentCaseColumns_eachMapsOnItsOwnIndex() {
        SqlResult rows = new SqlResult(
                List.of(new ColumnHeader("shape", ColumnType.VARCHAR),   // 첨부 표 — 이미 라벨
                        new ColumnHeader("SHAPE", ColumnType.VARCHAR)),  // main DB — 코드값
                List.<Object[]>of(new Object[]{"환봉", "RB"}));

        Map<String, Map<String, String>> reverseMap = new HashMap<>();
        reverseMap.put("shape", Map.of("RB", "환봉", "WR", "선재"));

        Map<String, String> resultColToColumnHint = new HashMap<>();
        resultColToColumnHint.put("shape", "shape");
        resultColToColumnHint.put("SHAPE", "shape");

        Set<Integer> mapped = codeMappingLoader.applyCodeMapping(rows, reverseMap, resultColToColumnHint);

        Object[] row = rows.rows().get(0);
        assertThat(row[0]).isEqualTo("환봉");  // 첨부 표 라벨은 사전에 키가 없어 no-op (idempotent-safe)
        assertThat(row[1]).isEqualTo("환봉");  // main 코드값이 라벨로 덮인다 — 이게 빠져 있었다
        assertThat(mapped).containsExactly(1);
    }

    /**
     * Purpose: incident — 2026-09 Oracle NUMBER 가 0 으로 끝나는 코드(10·20·100)를 scale&lt;0 BigDecimal({@code 1E+1})로 줘서, 글자로
     * 바꾸면 "1E+1" 이 되어 사전의 "10" 과 안 맞았다. 0 으로 안 끝나는 11 만 이름이 붙고 10·20 은 코드로 남았으며 오류도 안내도
     * 없었다. 셀이 숫자면 그 값의 평문 표기로 사전을 찾는지 잠근다.
     */
    @Test
    void numericCodeEndingInZero_isLabeledLikeAnyOtherCode() {
        SqlResult rows = sqlResult(List.of(col("STAT_CD")),
                new Object[]{new BigDecimal("1E+1")},
                new Object[]{new BigDecimal("11")},
                new Object[]{new BigDecimal("2E+1")},
                new Object[]{new BigDecimal("1E+2")});
        Map<String, Map<String, String>> reverseMap = Map.of("STAT_CD",
                Map.of("10", "접수", "11", "검토", "20", "승인", "100", "종결"));

        Set<Integer> mapped = codeMappingLoader.applyCodeMapping(rows, reverseMap, Map.of("STAT_CD", "STAT_CD"));

        assertThat(rows.rows()).extracting(r -> r[0]).containsExactly("접수", "검토", "승인", "종결");
        assertThat(mapped).containsExactly(0);
    }

    /**
     * Purpose: invariant — 부동소수점 셀(FLOAT·DOUBLE·REAL 컬럼)도 숫자의 평문 표기로 사전을 찾는다. {@code 10.0} 은 {@code 10},
     * {@code 1.0E10} 은 {@code 10000000000} 이고, float 는 double 로 넓혀 생기는 자릿수 없이 {@code 0.1} 이다.
     */
    @Test
    void floatingPointCell_isReadInPlainNotation() {
        SqlResult rows = sqlResult(List.of(col("STAT_CD")),
                new Object[]{10.0d},
                new Object[]{1.0E10d},
                new Object[]{20.0f},
                new Object[]{0.1f});
        Map<String, Map<String, String>> reverseMap = Map.of("STAT_CD",
                Map.of("10", "접수", "10000000000", "검토", "20", "승인", "0.1", "종결"));

        Set<Integer> mapped = codeMappingLoader.applyCodeMapping(rows, reverseMap, Map.of("STAT_CD", "STAT_CD"));

        assertThat(rows.rows()).extracting(r -> r[0]).containsExactly("접수", "검토", "승인", "종결");
        assertThat(mapped).containsExactly(0);
    }
}
