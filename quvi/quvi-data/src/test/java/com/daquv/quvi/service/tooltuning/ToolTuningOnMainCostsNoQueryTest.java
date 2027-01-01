package com.daquv.quvi.service.tooltuning;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — tool 응답과 도구 정의마다 도는 Tool Tuning 조회는 DB 를 되묻지 않는다. main 커밋은 처음 한 번 version 을
 * 확인한 뒤로 text_store 도 LayerVersion 도 읽지 않고, Branch 는 시한 안에서 한 번만 읽는다. 그렇게 기억하는 탓에 Branch 의
 * Tool Tuning 이 꺼지거나 고친 값이 안 보이지는 않는다.
 */
class ToolTuningOnMainCostsNoQueryTest {

    private static final long MAIN = 10L;
    private static final long BRANCH = 11L;
    private static final String BODY = "{\"descriptions\":{\"ExecuteSql\":\"tuned\"},\"responses\":[]}";
    private static final String RESPONSE = "{\"success\":true}";

    private final TextStoreService textStore = mock(TextStoreService.class);
    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private ToolTuningService service;

    @BeforeEach
    void setUp() {
        ToolMainRepository tools = mock(ToolMainRepository.class);
        when(tools.findByVersionIdAndStatus(BRANCH, PromptStatus.ACTIVE))
                .thenReturn(List.of(ToolMain.builder().versionId(BRANCH).toolName("ExecuteSql").build()));
        service = new ToolTuningService(textStore, versions, mock(VersionWriteGuard.class), tools,
                mock(McpToolService.class));
    }

    private static LayerVersion version(String branchName) {
        return LayerVersion.builder().branchName(branchName).build();
    }

    private void stored(long versionId) {
        when(textStore.read(TextStoreEntityType.VERSION_TOOL_TUNING, String.valueOf(versionId), "body")).thenReturn(BODY);
    }

    @Test
    void mainCommitIsLookedUpOnceAndItsSlotIsNeverRead() {
        when(versions.findById(MAIN)).thenReturn(Optional.of(version(LayerVersion.MAIN_BRANCH_NAME)));
        stored(MAIN);

        for (int i = 0; i < 5; i++) {
            assertThat(service.tune(MAIN, "ExecuteSql", RESPONSE)).isEqualTo(RESPONSE);
            assertThat(service.descriptionOf(MAIN, "ExecuteSql")).isEmpty();
        }

        verify(versions, times(1)).findById(MAIN);
        verify(textStore, never()).read(any(), anyString(), anyString());
    }

    @Test
    void aVersionNotFoundYetIsNotRememberedAsMain() {
        when(versions.findById(BRANCH)).thenReturn(Optional.empty());
        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).isEmpty();

        // fork 의 트랜잭션이 커밋된 뒤
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version("tune-1")));
        stored(BRANCH);
        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).contains("tuned");
    }

    @Test
    void aBranchNamedLikeMainIsNotRememberedSinceItCanBeRenamed() {
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version("MAIN")));
        stored(BRANCH);
        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).isEmpty();

        // 이름을 바꾸는 편집은 같은 versionId 의 다음 조회에 새 이름으로 보인다
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version("tune-1")));
        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).contains("tuned");
    }

    @Test
    void aBranchIsReadOnceWithinTheWindowAndAgainAfterIt() {
        long[] now = {0L};
        service.nanoTime = () -> now[0];
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version("tune-1")));

        for (int i = 0; i < 5; i++) {
            assertThat(service.tune(BRANCH, "ExecuteSql", RESPONSE)).isEqualTo(RESPONSE);
            assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).isEmpty();
        }
        verify(versions, times(1)).findById(BRANCH);
        verify(textStore, times(1)).read(any(), anyString(), anyString());

        now[0] = ToolTuningService.BRANCH_CACHE_NANOS;
        stored(BRANCH);
        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).contains("tuned");
    }

    @Test
    void aWriteOnThisInstanceShowsAtOnce() {
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version("tune-1")));
        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).isEmpty();

        service.replace(BRANCH, new ToolTuning(Map.of("ExecuteSql", "tuned"), List.of()));
        stored(BRANCH);
        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).contains("tuned");

        service.deleteByScope(BRANCH);
        when(textStore.read(TextStoreEntityType.VERSION_TOOL_TUNING, String.valueOf(BRANCH), "body")).thenReturn(null);
        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).isEmpty();
    }
}
