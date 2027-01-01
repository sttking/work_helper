package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.migration.boot.StartupCorrections;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.repository.UniverseConfigRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * Purpose: refactor-safety — version 설정을 저장하다 저장소가 던진 예외는 그 형·메시지 그대로 호출자에게 간다.
 * 직렬화 실패로 감싸이면 DB 장애가 "직렬화 실패" 로 기록되고 형이 있는 업무 오류가 형 없는 500 이 된다.
 */
class VersionSettingWriteFailureTest {

    private final LayerVersionRepository layerVersionRepository = mock(LayerVersionRepository.class);
    private final VersionSettingService service = new VersionSettingService(mock(TextStoreService.class),
            layerVersionRepository, mock(UniverseConfigRepository.class), mock(VersionWriteGuard.class),
            mock(StartupCorrections.class));

    private final Setting setting = Setting.builder().tableTopK(5).build();

    @Test
    void storeFailure_reachesTheCallerUnwrapped() {
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("connection lost");
        doThrow(failure).when(layerVersionRepository).writeSettings(any(), anyString());

        assertThatThrownBy(() -> service.replace(1L, setting)).isSameAs(failure);
    }

    @Test
    void businessErrorFromTheStore_keepsItsType() {
        BusinessException failure = new BusinessException(ExceptionMessage.INTERNAL_ERROR, "store refused");
        doThrow(failure).when(layerVersionRepository).writeSettings(any(), anyString());

        assertThatThrownBy(() -> service.replace(1L, setting)).isSameAs(failure);
    }
}
