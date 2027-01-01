package com.daquv.quvi.service.sl;

import org.springframework.test.util.ReflectionTestUtils;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — inactive cascade 를 돌린 경로는 그 Version 의 변경을 내, 커밋 뒤에 expression 계열 색인 셋과
 * Join 인접 색인이 함께 비워진다.
 *
 * <p>버리지 않으면 이미 지워진 식·관계가 다음 조립까지 캐시에서 살아 있는 것처럼 프롬프트에 실린다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("inactive cascade 뒤에는 expression·join 색인을 함께 버린다")
class InactiveCascadeInvalidatesIndexesTest {

    private static final Long VERSION_ID = 1L;
    private static final Long TABLE_ID = 10L;
    private static final Long COLUMN_ID = 100L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SlCascadeService cascadeService;
    @Mock private VersionWriteGuard versionWriteGuard;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks private SemanticLayerService service;

    @Test
    @DisplayName("Semantic Column 을 삭제하면 expression 색인 셋과 Join 인접 색인을 버린다")
    void deleteColumn_invalidatesExpressionAndJoinIndexes() {
        SemanticTable table = SemanticTable.builder()
                .versionId(VERSION_ID).name("orders").tableName("orders").build();
        SemanticColumn column = column("legacy_flag", ColumnVisibility.DEPRECATED);
        givenTableAndColumn(table, column);
        given(cascadeService.computeImpactForColumns(any(), any(), any()))
                .willReturn(emptyImpact(column));

        service.deleteColumn(VERSION_ID, COLUMN_ID, true);

        verifyIndexesInvalidated();
    }

    @Test
    @DisplayName("컬럼을 일괄 EXCLUDED 로 내리며 cascade 가 돌면 expression 색인 셋과 Join 인접 색인을 버린다")
    void bulkExclude_invalidatesExpressionAndJoinIndexes() {
        SemanticTable table = SemanticTable.builder()
                .versionId(VERSION_ID).name("orders").tableName("orders").build();
        SemanticColumn column = column("amount", ColumnVisibility.INCLUDED);
        givenTableAndColumn(table, column);
        given(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, TABLE_ID))
                .willReturn(List.of(column));
        SemanticExpression dependent = SemanticExpression.builder()
                .versionId(VERSION_ID).name("net_amount").expr("amount - discount").build();
        SlCascadeService.InactiveCascadeImpact impact = new SlCascadeService.InactiveCascadeImpact(
                VERSION_ID, List.of(column), List.of(dependent), List.of());
        given(cascadeService.computeImpactForColumns(any(), any(), any())).willReturn(impact);
        given(cascadeService.accessRulesUsing(any(), any(), any())).willReturn(List.of());

        service.setColumnStatuses(VERSION_ID, TABLE_ID, List.of(COLUMN_ID), ColumnVisibility.EXCLUDED, true);

        verifyIndexesInvalidated();
    }

    private void givenTableAndColumn(SemanticTable table, SemanticColumn column) {
        given(tableRepository.findById(any())).willReturn(Optional.of(table));
        given(columnRepository.findById(any())).willReturn(Optional.of(column));
    }

    private SemanticColumn column(String name, ColumnVisibility visibility) {
        SemanticColumn column = SemanticColumn.builder()
                .versionId(VERSION_ID).tableId(TABLE_ID).name(name).column(name)
                .type("varchar").visibility(visibility).build();
        ReflectionTestUtils.setField(column, "columnId", COLUMN_ID);
        return column;
    }

    private SlCascadeService.InactiveCascadeImpact emptyImpact(SemanticColumn column) {
        return new SlCascadeService.InactiveCascadeImpact(
                VERSION_ID, List.of(column), List.of(), List.of());
    }

    private void verifyIndexesInvalidated() {
        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(VERSION_ID));
    }
}
