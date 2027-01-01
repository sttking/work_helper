package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.dto.query.ColumnMetadata;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SlVersionSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-06-18 NO_EXECUTION bare 대문자 컬럼 null 회귀의 근본 수정 잠금.
 *          {@link SemanticService#findNameLabelMapByVersionId}가 semantic column 이름만이 아니라 physical
 *          column 으로도, 그리고 양쪽 모두 정규화(lowercase)해 색인하는지 확인한다.
 *          (결과 header 는 쓴 이름 그대로라 두 이름 어느 쪽으로도 오고, resolveLabelMap 은 semantic column 이름으로
 *          조회 — 한 맵이 두 네임스페이스를 동시에 만족해야 한다.)
 *          축이 부딪힐 때의 순위도 여기서 잠근다: 운영자가 손댄 라벨 &gt; semantic column 이름 &gt; physical column,
 *          동률은 먼저 온 것(semantic column 이름 asc). version 컨텍스트는 NL2SQL 진입점이 resolve해
 *          versionId 로 전달하므로, 이 메서드는 main 재유도/검증 없이 그 versionId 로 순수 lookup 만 한다.
 */
@ExtendWith(MockitoExtension.class)
class SemanticServiceLabelMapTest {

    private static final Long VERSION = 10L;

    @Mock private SettingService quviSettingService;
    @Mock private SlVersionSerializer slVersionSerializer;
    @Mock private SemanticTableRepository semanticTableRepository;
    @Mock private SemanticColumnRepository semanticColumnRepository;
    @Mock private SemanticExpressionRepository semanticExpressionRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private ActiveMainManifestCache activeMainManifestCache;

    @InjectMocks
    private SemanticService semanticService;

    /** versionId → model → element 조회만 스텁한다 (version 재resolve 경로 없음). */
    private void stubColumns(List<SemanticColumn> elements) {
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION))
                .thenReturn(List.of(mock(SemanticTable.class)));
        when(semanticColumnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any()))
                .thenReturn(elements);
    }

    private static SemanticColumn element(String name, String column, String label, String type) {
        return SemanticColumn.builder()
                .versionId(VERSION)
               .tableId(100L).name(name).column(column).label(label).type(type)
                .visibility(ColumnVisibility.INCLUDED).build();
    }

    /** name(논리명)과 물리 column 양쪽으로, 모두 정규화(lowercase)해 색인한다. */
    @Test
    void indexesByBothNameAndColumn_normalized() {
        // Given: name 은 논리명("은행명"), 물리 column 은 대문자("BNK_NM")
        stubColumns(List.of(element("은행명", "BNK_NM", "은행 이름", "varchar")));

        // When
        Map<String, SemanticService.LabelWithType> map = semanticService.findNameLabelMapByVersionId(VERSION);

        // Then: name 네임스페이스(resolveLabelMap) + 물리 column 네임스페이스(resolve) 둘 다 히트
        assertThat(map.get("은행명").label()).isEqualTo("은행 이름");   // element name 키
        assertThat(map.get("bnk_nm").label()).isEqualTo("은행 이름");   // 물리 column 키, 정규화됨
    }

    /** 같은 물리 column 을 공유하는 두 element 충돌 시, 순위가 같으면 먼저 온 것(name asc)이 이긴다. */
    @Test
    void columnKeyCollision_firstWins() {
        // Given: A·B 가 같은 물리 column "x"(대소문자만 다름)를 공유
        stubColumns(List.of(
                element("a", "x", "LA", "varchar"),
                element("b", "X", "LB", "varchar")));

        // When
        Map<String, SemanticService.LabelWithType> map = semanticService.findNameLabelMapByVersionId(VERSION);

        // Then: name 키는 각각, 충돌하는 column 키 "x" 는 먼저 들어온 A 유지
        assertThat(map.get("a").label()).isEqualTo("LA");
        assertThat(map.get("b").label()).isEqualTo("LB");
        assertThat(map.get("x").label()).isEqualTo("LA");
    }

    /**
     * 결과 header 는 쓴 이름 그대로다 — semantic 이름으로 쓴 열도, physical 이름으로 쓴 열도 제 semantic column 의 라벨을
     * 받는다. 한 semantic column 의 이름과 다른 semantic column 의 physical column 이 같은 글자로 부딪히면 semantic 이름이
     * 이긴다.
     */
    @Test
    void semanticNameAxisBeatsPhysicalColumnAxis() {
        // Given: A 의 semantic 이름과 B 의 physical column 이 같은 문자열 "x" 를 두고 부딪힌다
        stubColumns(List.of(
                element("x", "a_col", "LA", "varchar"),
                element("b", "x", "LB", "varchar")));

        // When
        Map<String, SemanticService.LabelWithType> map = semanticService.findNameLabelMapByVersionId(VERSION);

        // Then: "x" 는 A 의 semantic 이름이다. 두 semantic column 의 겹치지 않는 이름은 어느 쪽으로도 제 라벨이다
        assertThat(map.get("x").label()).isEqualTo("LA");
        assertThat(map.get("a_col").label()).isEqualTo("LA");
        assertThat(map.get("b").label()).isEqualTo("LB");
    }

    /**
     * incident — 2026-09-16. 같은 컬럼명이 여러 model 에 있을 때 운영자가 손으로 단 라벨이
     * import 기본값(label = 컬럼명)에 밀려, 결과에도 라벨 프롬프트에도 한글이 안 찍혔다.
     */
    @Test
    void curatedLabelWinsOverImportDefault() {
        // Given: 주문 model 은 import 기본값 그대로, 고객 model 은 운영자가 한글로 바꿨다
        stubColumns(List.of(
                element("주문.사용자ID", "user_id", "user_id", "varchar"),
                element("고객.사용자ID", "user_id", "고객번호", "varchar")));

        // When
        Map<String, SemanticService.LabelWithType> map = semanticService.findNameLabelMapByVersionId(VERSION);

        // Then: 나중에 왔어도 손댄 라벨이 이긴다 (first-wins 보다 위)
        assertThat(map.get("user_id").label()).isEqualTo("고객번호");
    }

    /** name 이 없는 element 도 물리 column 축으로는 잡힌다 — 헤더는 그 이름으로 돌아온다. */
    @Test
    void columnWithoutName_stillIndexedByColumn() {
        stubColumns(List.of(element(null, "USER_NM", "사용자 이름", "varchar")));

        Map<String, SemanticService.LabelWithType> map = semanticService.findNameLabelMapByVersionId(VERSION);

        assertThat(map.get("user_nm").label()).isEqualTo("사용자 이름");
    }

    private static SemanticTable model(Long tableId, Long universeSourceId, String tableName) {
        SemanticTable model = SemanticTable.builder()
                .versionId(VERSION).universeSourceId(universeSourceId)
                .name("m" + tableId).tableName(tableName).build();
        ReflectionTestUtils.setField(model, "tableId", tableId);
        return model;
    }

    private static SemanticColumn element(Long tableId, String column, String label) {
        return SemanticColumn.builder()
                .versionId(VERSION)
                .tableId(tableId).column(column).label(label).type("NUMBER")
                .visibility(ColumnVisibility.INCLUDED).build();
    }

    /**
     * incident — 2026-10-01: 한 테이블의 컬럼이 같은 컬럼명을 가진 다른 테이블의 라벨로 나갔다.
     * 테이블 축에서는 각 테이블이 제 라벨로 찾히고, 테이블 이름이 같아도 소스가 다르면 섞이지 않는다.
     */
    @Test
    void tableAxisKeepsEachTablesOwnLabel_perSource() {
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(
                model(1L, 7L, "RECEIPT_DTL"), model(2L, 7L, "ORDER_DTL"), model(3L, 8L, "RECEIPT_DTL")));
        when(semanticColumnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any()))
                .thenReturn(List.of(
                        element(2L, "AMT", "입금금액"),
                        element(1L, "AMT", "입금금액·배정금액"),
                        element(3L, "AMT", "다른 소스의 입금금액")));

        SemanticService.LabelMaps maps = semanticService.findLabelMapsByVersionId(VERSION);

        assertThat(maps.lookup(new ColumnMetadata.SourceTable(7L, "receipt_dtl"), "amt"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("입금금액·배정금액");
        assertThat(maps.lookup(new ColumnMetadata.SourceTable(7L, "ORDER_DTL"), "AMT"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("입금금액");
        assertThat(maps.lookup(new ColumnMetadata.SourceTable(8L, "RECEIPT_DTL"), "AMT"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("다른 소스의 입금금액");
        // 소스를 모르면 테이블 축은 답하지 않는다 — 컬럼명만의 축이 폴백이다
        assertThat(maps.lookup(new ColumnMetadata.SourceTable(null, "RECEIPT_DTL"), "AMT")).isNull();
        assertThat(maps.byName().get("amt")).isNotNull();
    }

    /**
     * invariant — 결과 헤더의 소속은 schema 없이 소스와 테이블 이름까지만 온다. 한 소스에 같은 이름의 테이블이
     * schema 마다 있으면 그 테이블들의 라벨이 모두 같을 때만 테이블 축이 답하고, 갈리면 한쪽 라벨을 고르지 않는다
     * (빈 라벨로 답해 컬럼명만의 축으로도 내려가지 않는다).
     */
    @Test
    void tableAxisDoesNotPickOneOfSameNamedTablesInASource() {
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(
                model(1L, 7L, "RECEIPT_DTL"), model(2L, 7L, "receipt_dtl")));
        when(semanticColumnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any()))
                .thenReturn(List.of(
                        element(1L, "AMT", "입금금액"),
                        element(2L, "AMT", "배정금액"),
                        element(1L, "BR_CD", "지점코드"),
                        element(2L, "BR_CD", "지점코드"),
                        element(1L, "CUS_NO", "고객번호"),
                        element(2L, "CUS_NO", null)));

        SemanticService.LabelMaps maps = semanticService.findLabelMapsByVersionId(VERSION);

        assertThat(maps.lookup(new ColumnMetadata.SourceTable(7L, "RECEIPT_DTL"), "AMT"))
                .extracting(SemanticService.LabelWithType::label).isNull();
        assertThat(maps.lookup(new ColumnMetadata.SourceTable(7L, "RECEIPT_DTL"), "BR_CD"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("지점코드");
        assertThat(maps.lookup(new ColumnMetadata.SourceTable(7L, "RECEIPT_DTL"), "CUS_NO"))
                .as("한쪽에만 라벨이 있어도 그 라벨을 다른 테이블 컬럼에 붙이지 않는다")
                .extracting(SemanticService.LabelWithType::label).isNull();
    }

    /**
     * invariant — 쿼리 분해는 이름 해소 전 SQL 이라 테이블을 model 이름으로 부른다. 그 축은 결과 헤더의 테이블 축과
     * 따로 산다: 한 model 의 이름이 다른 model 의 물리 테이블 이름과 같아도 결과 헤더는 물리 테이블의 라벨을,
     * 분해는 그 이름의 model 라벨을 받는다.
     */
    @Test
    void tableAxisIsSeparateFromPhysicalTableAxis() {
        SemanticTable view = SemanticTable.builder()
                .versionId(VERSION).universeSourceId(7L).name("TB_ACCT").tableName("V_TB_ACCT").build();
        ReflectionTestUtils.setField(view, "tableId", 1L);
        SemanticTable ledger = SemanticTable.builder()
                .versionId(VERSION).universeSourceId(7L).name("계좌원장").tableName("TB_ACCT").build();
        ReflectionTestUtils.setField(ledger, "tableId", 2L);
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(view, ledger));
        when(semanticColumnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any()))
                .thenReturn(List.of(
                        element(1L, "BAL", "계좌잔액"),
                        element(2L, "BAL", "원장잔액")));

        SemanticService.LabelMaps maps = semanticService.findLabelMapsByVersionId(VERSION);

        assertThat(maps.lookup(new ColumnMetadata.SourceTable(7L, "TB_ACCT"), "BAL"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("원장잔액");
        assertThat(maps.lookupTable("tb_acct", "bal"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("계좌잔액");
        assertThat(maps.lookupTable("계좌원장", "BAL"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("원장잔액");
    }

    /**
     * 세 축이 같은 순위를 쓴다 — 한 semantic table 안에서 semantic 이름이 다른 semantic column 의 physical column 을 이기는
     * 것은 semantic table 축(이름 해소 전 어휘)에서도, 소속 physical table 축(결과 헤더)에서도 같다.
     */
    @Test
    void tableAxisPrefersSemanticName() {
        SemanticTable acct = model(1L, 7L, "TB_ACCT");
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(acct));
        when(semanticColumnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any()))
                .thenReturn(List.of(
                        SemanticColumn.builder().versionId(VERSION).tableId(1L).name("acno").column("VACNO")
                                .label("가상계좌번호").type("varchar").visibility(ColumnVisibility.INCLUDED).build(),
                        SemanticColumn.builder().versionId(VERSION).tableId(1L).name("real_acno").column("ACNO")
                                .label("계좌번호").type("varchar").visibility(ColumnVisibility.INCLUDED).build()));

        SemanticService.LabelMaps maps = semanticService.findLabelMapsByVersionId(VERSION);

        assertThat(maps.lookupTable("m1", "acno"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("가상계좌번호");
        assertThat(maps.lookup(new ColumnMetadata.SourceTable(7L, "TB_ACCT"), "acno"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("가상계좌번호");
        assertThat(maps.lookup(new ColumnMetadata.SourceTable(7L, "TB_ACCT"), "VACNO"))
                .extracting(SemanticService.LabelWithType::label).isEqualTo("가상계좌번호");
        assertThat(maps.byName().get("acno").label()).isEqualTo("가상계좌번호");
    }

    @Test
    void normalizeColumnKey_trimsAndLowercases() {
        assertThat(SemanticService.normalizeColumnKey("  BNK_NM ")).isEqualTo("bnk_nm");
        assertThat(SemanticService.normalizeColumnKey(null)).isNull();
    }
}
