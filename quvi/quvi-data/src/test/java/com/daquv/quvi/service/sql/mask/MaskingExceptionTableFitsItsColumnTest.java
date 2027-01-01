package com.daquv.quvi.service.sql.mask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.service.SettingService;

/**
 * Purpose: property — Masking Exception 표를 모든 관리 화면 묶음 × 그 묶음을 여는 모든 역할로 다 채워도 Universe 설정 행의 한 칸에 들어
 * 저장된다. 묶음이나 역할이 늘어 칸을 넘으면 사용자가 줄일 수 없는 값이라 여기서 먼저 깨진다.
 */
class MaskingExceptionTableFitsItsColumnTest {

    @Test
    void aFullTableIsSaved() {
        Map<Long, UniverseConfig> rows = new HashMap<>();
        Map<String, Map<String, String>> table = new LinkedHashMap<>();
        for (AdminScreenGroup group : AdminScreenGroup.values()) {
            Map<String, String> row = new LinkedHashMap<>();
            for (QuviRole role : group.openedBy()) {
                row.put(role.name(), MaskingExceptionService.Choice.ORIGINAL.name());
            }
            table.put(group.name(), row);
        }

        new MaskingExceptionService(UniverseConfigRows.inMemory(rows), mock(SettingService.class)).save(1L, table);

        assertThat(rows.get(1L).getMaskingException()).contains(AdminScreenGroup.values()[0].name());
    }
}
