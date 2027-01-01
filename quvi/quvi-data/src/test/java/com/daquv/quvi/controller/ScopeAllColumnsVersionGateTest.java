package com.daquv.quvi.controller;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 범위 표면에서 version 의 Semantic Column 을 한 요청으로 읽을 때, 자기 Universe 의 version 만 읽고
 * 안 주면 자기 Universe 의 main 을 읽는다.
 */
class ScopeAllColumnsVersionGateTest {

    private final SemanticLayerService layer = mock(SemanticLayerService.class);
    private final SlVersionService versions = mock(SlVersionService.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final ScopeSemanticLayerController controller = new ScopeSemanticLayerController(
            layer, mock(SemanticAccessRuleService.class), versions, mock(UniverseService.class), guard);

    @Test
    void aVersionOfAnotherUniverseIsRefused() {
        when(layer.getAllColumns(9L)).thenReturn(List.of(mock(SemanticColumn.class)));
        doThrow(new IllegalStateException("not own")).when(guard).requireVersion(9L);

        assertThatThrownBy(() -> controller.getAllColumns(9L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anOwnVersionReturnsItsColumns() {
        List<SemanticColumn> columns = List.of(mock(SemanticColumn.class));
        when(layer.getAllColumns(9L)).thenReturn(columns);

        assertThat(controller.getAllColumns(9L).getBody().getData()).isSameAs(columns);
    }

    @Test
    void withoutAVersionTheOwnMainIsRead() {
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(70L);
        when(guard.requireOwnUniverseId()).thenReturn(5L);
        when(versions.getMainVersionForUniverse(5L)).thenReturn(main);
        List<SemanticColumn> columns = List.of(mock(SemanticColumn.class));
        when(layer.getAllColumns(anyLong())).thenReturn(List.of());
        when(layer.getAllColumns(70L)).thenReturn(columns);

        assertThat(controller.getAllColumns(null).getBody().getData()).isSameAs(columns);
    }
}
