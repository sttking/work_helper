package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.SuccessResponse;

/**
 * Purpose: invariant — the Auto-close Rule's preview (op test previewClose) lists the open Branches of the person's Universe
 * that a sweep with the given idle days would close now, writes and closes nothing, and is read by everyone who reads the
 * rule; it takes the idle days alone.
 *
 * Rule: SV-I28
 */
class BranchAutoClosePreviewTest {

    private static final SettingScope SCOPE = new SettingScope("user1", 7L, 70L);

    private final SlVersionController versions = mock(SlVersionController.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<SlVersionController> provider = mock(ObjectProvider.class);
    private final BranchAutoCloseSettingArea area = new BranchAutoCloseSettingArea(provider);

    {
        when(provider.getObject()).thenReturn(versions);
    }

    @Test
    void theSweepsBranchesAreListedForTheGivenDays_andNothingIsSaved() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("versionId", 71L);
        row.put("branchName", "old-work");
        row.put("createdBy", "user2");
        row.put("lastActivityAt", LocalDateTime.of(2026, 11, 1, 9, 0));
        when(versions.previewAutoClose(7L, 14)).thenReturn(ResponseEntity.ok(SuccessResponse.success(List.of(row))));

        Object out = area.test(SCOPE, "previewClose", null, Map.of("idleDays", 14));

        assertThat(out).isInstanceOf(Map.class);
        Map<?, ?> result = (Map<?, ?>) out;
        assertThat(result.get("idleDays")).isEqualTo(14);
        assertThat(result.get("count")).isEqualTo(1);
        assertThat((List<?>) result.get("branches")).hasSize(1);
        assertThat(((List<?>) result.get("branches")).get(0)).isEqualTo(row);
        verify(versions, never()).saveAutoCloseRule(any());
    }

    @Test
    void aLongListIsCutAndSaysSo() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            rows.add(Map.of("versionId", (long) i));
        }
        when(versions.previewAutoClose(7L, 1)).thenReturn(ResponseEntity.ok(SuccessResponse.success(rows)));

        Map<?, ?> result = (Map<?, ?>) area.test(SCOPE, "previewClose", null, Map.of("idleDays", 1));

        assertThat(result.get("count")).isEqualTo(250);
        assertThat((List<?>) result.get("branches")).hasSize(200);
        assertThat(result.get("truncated")).isEqualTo(true);
    }

    @Test
    void itTakesTheIdleDaysAlone_asAWholeNumberOfAtLeastOne() {
        for (Map<String, Object> bad : List.<Map<String, Object>>of(Map.of(), Map.of("idleDays", 0),
                Map.of("idleDays", 1.5), Map.of("idleDays", 7, "branch", "x"))) {
            assertThatThrownBy(() -> area.test(SCOPE, "previewClose", null, bad)).as(bad.toString())
                    .isInstanceOf(SettingRefusal.class);
        }
        assertThatThrownBy(() -> area.test(SCOPE, "previewClose", "1", Map.of("idleDays", 7)))
                .isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> area.test(SCOPE, "other", null, Map.of("idleDays", 7)))
                .isInstanceOf(SettingRefusal.class);
        verify(versions, never()).previewAutoClose(anyLong(), anyInt());
    }

    @Test
    void everyoneWhoReadsTheRuleMayPreviewIt() {
        assertThat(area.testers()).isEqualTo(QuviRole.CURATION_READERS).isEqualTo(area.readers());
        assertThat(area.tests()).containsOnlyKeys("previewClose");
    }
}
