package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — 범위 개요는 그 Universe 에 main 이 아직 없어도 좌표(universeId·이름)를 내고 versionId 만 비운다. throwing
 * 조회를 쓰면 화면이 자기가 선 범위조차 못 보이고 404 가 간다.
 */
class ScopeOverviewWithoutMainTest {

    private final SlVersionService versions = mock(SlVersionService.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final ScopeSemanticLayerController controller = new ScopeSemanticLayerController(
            mock(SemanticLayerService.class), mock(SemanticAccessRuleService.class), versions, universes, guard);

    @Test
    void aUniverseWithoutAMainStillReportsItsCoordinate() {
        when(guard.requireOwnUniverseId()).thenReturn(5L);
        when(universes.nameOf(5L)).thenReturn("영업");
        when(versions.findMainVersionForUniverse(5L)).thenReturn(Optional.empty());

        ResponseEntity<SuccessResponse<Map<String, Object>>> response = controller.overview();

        Map<String, Object> body = response.getBody().getData();
        assertThat(body).containsEntry("universeId", 5L).containsEntry("universeName", "영업");
        assertThat(body.get("versionId")).isNull();
    }

    @Test
    void aUniverseWithAMainReportsItsVersion() {
        when(guard.requireOwnUniverseId()).thenReturn(5L);
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(70L);
        when(versions.findMainVersionForUniverse(5L)).thenReturn(Optional.of(main));

        assertThat(controller.overview().getBody().getData()).containsEntry("versionId", 70L);
    }
}
