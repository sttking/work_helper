package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `SemanticLayerService` 의 element lifecycle 가드 + cascade contract
 *          (element type 상태 머신).
 *            (1) **INCLUDED ↔ EXCLUDED 만 수동 전환** 허용 — EXCLUDED 전환은 dependent
 *                (expression / join) 를 *삭제하지 않고 유지* (가역 숨김, status 축
 *                비대칭). dependent 삭제는 DEPRECATED(import-from-db) / 물리 DELETE 만.
 *            (2) **DEPRECATED 는 import-from-db 에서만 마킹** — `updateColumn` 가 dto.visibility
 *                =DEPRECATED 거부. 운영자가 수동으로 DEPRECATED 설정 금지 (DB schema 와 SL
 *                의 source of truth 갈라짐 차단)
 *            (3) **DELETE 는 DEPRECATED 상태에서만 허용** — INCLUDED/EXCLUDED 직접 delete
 *                금지. 일단 DEPRECATED 표시 후 cascade preview → delete 의 명시적 2-step
 *            (4) Element.name 변경은 별도 rename cascade 로 본문 식별자 치환 (`SqlIdentifier
 *                Rewriter` + `SlCascadeService`)
 *          element type 상태 머신 깨지면 SL graph 무결성 + eval goldSql 영향도 ripple.
 *
 * Rule: SL-I39, SL-I40, SL-I41, SL-I43, SL-I44, SL-I47
 */
@ExtendWith(MockitoExtension.class)
class SemanticLayerLifecycleTest {

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private SlCascadeService cascadeService;
    @Mock private SlValidationService validationService;
    @Mock private VersionWriteGuard versionWriteGuard;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private TableSourceCommentHelper tableSourceCommentHelper;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private SemanticAccessRuleRepository accessRuleRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private UniverseService universeService;

    @Mock private SemanticContexts semanticContexts;

    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private SemanticLayerService service;

    // ========== updateColumn: DEPRECATED 전환 가드 ==========

    @Test
    @DisplayName("updateColumn 가 dto.visibility=DEPRECATED 를 거부한다 — DEPRECATED 는 import-from-db 만")
    void updateColumn_rejectsManualDeprecatedTransition() {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));

        SlColumnDto dto = new SlColumnDto();
        dto.setName("amount");
        dto.setVisibility(ColumnVisibility.DEPRECATED);

        assertThatThrownBy(() -> service.updateColumn(VERSION_ID, 11L, dto, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DEPRECATED");
        verify(columnRepository, never()).save(any());
    }

    @Test
    @DisplayName("이미 DEPRECATED 인 element 의 dto.visibility=DEPRECATED 는 통과 (재마킹 idempotent)")
    void updateColumn_allowsDeprecatedNoop() {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "amount",
                ColumnVisibility.DEPRECATED, "number", "amount");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        SlColumnDto dto = new SlColumnDto();
        dto.setName("amount");
        dto.setVisibility(ColumnVisibility.DEPRECATED);
        dto.setLabel("amt");

        SemanticLayerService.ColumnUpdate result = service.updateColumn(VERSION_ID, 11L, dto, false);
        assertThat(result).isInstanceOf(SemanticLayerService.ColumnSaved.class);
        verify(columnRepository).save(any());
    }

    // ========== updateColumn: EXCLUDED 전환 — 질의 표면에서 내려가므로 dependent 를 걷는다 ==========

    @Test
    @DisplayName("INCLUDED→EXCLUDED 전환은 그 컬럼을 가리키던 파생 정의를 함께 걷는다")
    void updateColumn_excludeTransition_cascadesDependents() {
        // 숨김은 element 에만 걸 수 있다 — expression / join 에는 상태 축이 없어 가려질 방법이 없고,
        // 남기면 가린 컬럼의 이름이 그 식을 통해 프롬프트로 그대로 샌다.
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        SlCascadeService.InactiveCascadeImpact impact = new SlCascadeService.InactiveCascadeImpact(
                VERSION_ID, List.of(element),
                List.of(SlTestFixtures.createExpression(20L, "x", "SUM(amount)")), List.of());
        when(cascadeService.computeImpactForColumns(eq(VERSION_ID), any(), any())).thenReturn(impact);

        SlColumnDto dto = new SlColumnDto();
        dto.setName("amount");
        dto.setVisibility(ColumnVisibility.EXCLUDED);

        service.updateColumn(VERSION_ID, 11L, dto, true);

        verify(cascadeService).executeInactiveCascade(impact);
        verify(columnRepository).save(any());
    }

    @Test
    @DisplayName("EXCLUDED 전환에 걷을 것이 있으면 cascade=false 는 preview 를 돌려준다 (경고 모달)")
    void updateColumn_excludeTransition_returnsPreviewWhenCascadeFalse() {
        // 비가역 삭제라 조용히 일어나지 않는다 — DEPRECATED·DELETE 와 같은 preview·모달 경로다.
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));
        SlCascadeService.InactiveCascadeImpact impact = new SlCascadeService.InactiveCascadeImpact(
                VERSION_ID, List.of(element),
                List.of(SlTestFixtures.createExpression(20L, "x", "SUM(amount)")), List.of());
        when(cascadeService.computeImpactForColumns(eq(VERSION_ID), any(), any())).thenReturn(impact);
        CascadeDeletePreviewDto preview = CascadeDeletePreviewDto.builder().build();
        when(cascadeService.buildPreview(impact)).thenReturn(preview);

        SlColumnDto dto = new SlColumnDto();
        dto.setName("amount");
        dto.setVisibility(ColumnVisibility.EXCLUDED);

        SemanticLayerService.ColumnUpdate result = service.updateColumn(VERSION_ID, 11L, dto, false);

        assertThat(result).isEqualTo(new SemanticLayerService.ColumnCascadePreview(preview));
        verify(cascadeService, never()).executeInactiveCascade(any());
        verify(columnRepository, never()).save(any());
    }

    @Test
    @DisplayName("EXCLUDED 전환 + name 변경 동시 → rename 이 먼저 돌고 그 다음 dependent 를 걷는다")
    void updateColumn_excludeWithRename_renamesThenCascades() {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticExpression depExpr = SlTestFixtures.createExpression(20L, "x", "SUM(amount)");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        SlCascadeService.RenameCascadeImpact impact = new SlCascadeService.RenameCascadeImpact(
                VERSION_ID, SlCascadeService.RenameKind.COLUMN, "Orders", "amount",
                List.of(depExpr), List.of());
        when(cascadeService.computeRenameImpact(anyLong(), eq(SlCascadeService.RenameKind.COLUMN),
                eq(model), eq(element), eq("amount"))).thenReturn(impact);
        SlCascadeService.InactiveCascadeImpact inactive = new SlCascadeService.InactiveCascadeImpact(
                VERSION_ID, List.of(element), List.of(depExpr), List.of());
        when(cascadeService.computeImpactForColumns(eq(VERSION_ID), any(), any())).thenReturn(inactive);

        SlColumnDto dto = new SlColumnDto();
        dto.setName("revenue");
        dto.setVisibility(ColumnVisibility.EXCLUDED);

        service.updateColumn(VERSION_ID, 11L, dto, true);

        InOrder order = inOrder(cascadeService);
        order.verify(cascadeService).executeRenameCascade(impact, "revenue");
        order.verify(cascadeService).executeInactiveCascade(inactive);
        verify(columnRepository).save(any());
    }

    // ========== updateColumn: rename cascade ==========

    @Test
    @DisplayName("Element.name 변경 + dependent 있음 + cascade=false → rename preview 반환")
    void updateColumn_rename_returnsPreviewWhenCascadeFalse() {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "revenue",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticExpression depExpr = SlTestFixtures.createExpression(20L, "x", "SUM(revenue)");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));

        SlCascadeService.RenameCascadeImpact impact = new SlCascadeService.RenameCascadeImpact(
                VERSION_ID, SlCascadeService.RenameKind.COLUMN, "Orders", "revenue",
                List.of(depExpr), List.of());
        when(cascadeService.computeRenameImpact(anyLong(), eq(SlCascadeService.RenameKind.COLUMN),
                eq(model), eq(element), eq("revenue"))).thenReturn(impact);
        CascadeDeletePreviewDto preview = CascadeDeletePreviewDto.builder().hasDependencies(true).build();
        when(cascadeService.buildPreview(impact)).thenReturn(preview);

        SlColumnDto dto = new SlColumnDto();
        dto.setName("income");
        dto.setVisibility(ColumnVisibility.INCLUDED);

        SemanticLayerService.ColumnUpdate result = service.updateColumn(VERSION_ID, 11L, dto, false);
        assertThat(result).isEqualTo(new SemanticLayerService.ColumnCascadePreview(preview));
        verify(cascadeService, never()).executeRenameCascade(any(), any());
        verify(columnRepository, never()).save(any());
    }

    @Test
    @DisplayName("Element.name 변경 + cascade=true → executeRenameCascade(impact, newName) 호출 후 element 저장")
    void updateColumn_rename_executesCascade() {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "revenue",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticExpression depExpr = SlTestFixtures.createExpression(20L, "x", "SUM(revenue)");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        SlCascadeService.RenameCascadeImpact impact = new SlCascadeService.RenameCascadeImpact(
                VERSION_ID, SlCascadeService.RenameKind.COLUMN, "Orders", "revenue",
                List.of(depExpr), List.of());
        when(cascadeService.computeRenameImpact(anyLong(), eq(SlCascadeService.RenameKind.COLUMN),
                eq(model), eq(element), eq("revenue"))).thenReturn(impact);

        SlColumnDto dto = new SlColumnDto();
        dto.setName("income");
        dto.setVisibility(ColumnVisibility.INCLUDED);

        service.updateColumn(VERSION_ID, 11L, dto, true);
        verify(cascadeService).executeRenameCascade(impact, "income");
        verify(columnRepository).save(any());
    }

    @Test
    @DisplayName("Element.name 변경 요청이 함께 실어 온 자기 설명의 인용도 새 이름으로 저장된다")
    void updateColumn_rename_rewritesOwnDescriptionCitation() {
        // 화면·agent 는 설명을 함께 보낸다 — 그대로 저장하면 cascade 가 고친 자기 설명을 옛 이름 인용으로 다시 덮는다.
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "revenue",
                ColumnVisibility.INCLUDED, "number", "amount");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(cascadeService.computeRenameImpact(anyLong(), eq(SlCascadeService.RenameKind.COLUMN),
                eq(model), eq(element), eq("revenue"))).thenReturn(new SlCascadeService.RenameCascadeImpact(
                        VERSION_ID, SlCascadeService.RenameKind.COLUMN, "Orders", "revenue", List.of(), List.of()));

        SlColumnDto dto = new SlColumnDto();
        dto.setName("income");
        dto.setVisibility(ColumnVisibility.INCLUDED);
        dto.setDescription("[[Orders.revenue]] 는 매출, [[Items.revenue]] 와 다르다");

        service.updateColumn(VERSION_ID, 11L, dto, true);

        verify(columnDescriptionHelper).write(VERSION_ID, 11L, "[[Orders.income]] 는 매출, [[Items.revenue]] 와 다르다");
    }

    // ========== updateTable: rename cascade — blank name → tableName fallback ==========

    @Test
    @DisplayName("Model.name 비움 + dependent 있음 + cascade=true → tableName 으로 resolved newName 으로 cascade 실행")
    void updateTable_blankNameFallback_executesCascadeWithTableName() {
        // 운영자가 wrapper name 을 비워서 @PrePersist 에 의한 tableName 자동 채움을 trigger 하는 경우.
        // cascade 가 그 fallback 까지 모사해 expression/join/evalCase 본문을 "Orders" → "orders" 로 치환해야 한다.
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticExpression depExpr = SlTestFixtures.createExpression(20L, "x", "SUM(Orders.amount)");
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));
        when(tableRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        SlCascadeService.RenameCascadeImpact impact = new SlCascadeService.RenameCascadeImpact(
                VERSION_ID, SlCascadeService.RenameKind.TABLE, "Orders", "Orders",
                List.of(depExpr), List.of());
        when(cascadeService.computeRenameImpact(anyLong(), eq(SlCascadeService.RenameKind.TABLE),
                eq(model), eq(null), eq("Orders"))).thenReturn(impact);

        SlTableDto dto = new SlTableDto();
        dto.setName("");
        dto.setTableName("orders");

        service.updateTable(VERSION_ID, 1L, dto, true);
        verify(cascadeService).executeRenameCascade(impact, "orders");
        verify(tableRepository).save(any());
    }

    @Test
    @DisplayName("Element.name 비움 + dependent 있음 + cascade=true → column 으로 resolved newName 으로 cascade 실행")
    void updateColumn_blankNameFallback_executesCascadeWithColumn() {
        // updateColumn 쪽도 동일: dto.name 을 비우면 @PrePersist 가 element.column 으로 채우므로
        // cascade 도 "revenue" → "amount" (column) 으로 본문 rewrite.
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "revenue",
                ColumnVisibility.INCLUDED, "number", "amount");
        SemanticExpression depExpr = SlTestFixtures.createExpression(20L, "x", "SUM(revenue)");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));
        when(columnRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        SlCascadeService.RenameCascadeImpact impact = new SlCascadeService.RenameCascadeImpact(
                VERSION_ID, SlCascadeService.RenameKind.COLUMN, "Orders", "revenue",
                List.of(depExpr), List.of());
        when(cascadeService.computeRenameImpact(anyLong(), eq(SlCascadeService.RenameKind.COLUMN),
                eq(model), eq(element), eq("revenue"))).thenReturn(impact);

        SlColumnDto dto = new SlColumnDto();
        dto.setName("");
        dto.setVisibility(ColumnVisibility.INCLUDED);

        service.updateColumn(VERSION_ID, 11L, dto, true);
        verify(cascadeService).executeRenameCascade(impact, "amount");
        verify(columnRepository).save(any());
    }

    // ========== deleteColumn: DEPRECATED 가드 ==========

    @Test
    @DisplayName("INCLUDED element 의 deleteColumn 는 거부된다 — DEPRECATED 만 허용")
    void deleteColumn_rejectsNonDeprecated() {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));

        assertThatThrownBy(() -> service.deleteColumn(VERSION_ID, 11L, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DEPRECATED");
        verify(columnRepository, never()).deleteById(any(SemanticColumn.PK.class));
    }

    @Test
    @DisplayName("EXCLUDED element 의 deleteColumn 도 거부된다")
    void deleteColumn_rejectsExcluded() {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "hidden",
                ColumnVisibility.EXCLUDED, "string", "hidden_col");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));

        assertThatThrownBy(() -> service.deleteColumn(VERSION_ID, 11L, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DEPRECATED");
        verify(columnRepository, never()).deleteById(any(SemanticColumn.PK.class));
    }

    @Test
    @DisplayName("DEPRECATED element 의 deleteColumn + cascade=true → executeInactiveCascade + 자기 row 삭제")
    void deleteColumn_deprecated_proceedsWithCascade() {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn element = createColumn(11L, 1L, "legacy",
                ColumnVisibility.DEPRECATED, "string", "legacy_col");
        when(columnRepository.findById(new SemanticColumn.PK(11L, VERSION_ID))).thenReturn(Optional.of(element));
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));

        SlCascadeService.InactiveCascadeImpact impact = SlCascadeService.InactiveCascadeImpact.empty(VERSION_ID);
        when(cascadeService.computeImpactForColumns(anyLong(), eq(model), any())).thenReturn(impact);

        service.deleteColumn(VERSION_ID, 11L, true);
        verify(cascadeService).executeInactiveCascade(impact);
        verify(columnDescriptionHelper).delete(VERSION_ID, 11L);
        verify(columnRepository).deleteById(new SemanticColumn.PK(11L, VERSION_ID));
    }

    // ========== deleteTable: RLS cleanup (FK 없는 논리 자식) ==========

    @Test
    @DisplayName("deleteTable 은 element 와 함께 model 의 Access Rule 도 명시 정리한다 (FK 없는 논리 자식)")
    void deleteTable_cleansAccessAlongsideColumns() {
        // RLS 는 model 의 자식이나 enforced DB FK 가 없어, 삭제 시 app 이 명시 정리하지 않으면 orphan.
        SemanticTable model = createTable(1L, "Orders", "orders");
        when(tableRepository.findById(new SemanticTable.PK(1L, VERSION_ID))).thenReturn(Optional.of(model));
        SlCascadeService.InactiveCascadeImpact impact =
                SlCascadeService.InactiveCascadeImpact.empty(VERSION_ID);
        when(cascadeService.computeImpactForTable(anyLong(), eq(model))).thenReturn(impact);

        service.deleteTable(VERSION_ID, 1L, true);

        verify(accessRuleRepository).deleteByVersionIdAndTableId(VERSION_ID, 1L);
        verify(columnRepository).deleteByVersionIdAndTableId(VERSION_ID, 1L);
        verify(tableRepository).deleteById(new SemanticTable.PK(1L, VERSION_ID));
    }
}
