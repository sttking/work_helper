package com.daquv.quvi.service.tooltuning;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionWriteGuard;

/**
 * Purpose: incident — Tool Tuning 저장이 text_store 의 DB 오류를 "직렬화 실패"로 바꿔 던져, 실패를 조사하는 사람이 엉뚱한 원인을 쫓고
 * 핸들러가 원래 예외 종류를 보지 못했다. 직렬화 실패만 직렬화 실패로 말하고 DB 오류는 그대로 나간다.
 */
class ToolTuningWriteKeepsTheDatabaseFailureTest {

    @Test
    void aDatabaseFailureOnWriteIsNotRelabelledAsASerializationFailure() {
        TextStoreService textStore = mock(TextStoreService.class);
        doThrow(new DataIntegrityViolationException("constraint")).when(textStore)
                .write(any(), anyString(), anyString(), anyString());
        ToolMainRepository tools = mock(ToolMainRepository.class);
        when(tools.findByVersionIdAndStatus(7L, PromptStatus.ACTIVE))
                .thenReturn(List.of(ToolMain.builder().versionId(7L).toolName("ExecuteSql").build()));
        ToolTuningService service = new ToolTuningService(textStore, mock(LayerVersionRepository.class),
                mock(VersionWriteGuard.class), tools, mock(McpToolService.class));

        assertThatThrownBy(() -> service.replace(7L, new ToolTuning(Map.of("ExecuteSql", "설명"), List.of())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
