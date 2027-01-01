package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeCheckService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.branch.SlPullRequestService;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Branch 의 Tool Tuning 은 diff 에는 보이지만 main 으로는 오르지 않는다. merge 가 쓰는 diff 에서는 빠지고
 * (그 키는 선택 대조용으로만 남는다), PR 에 담으려는 선택은 열리기 전에 거절된다. 거꾸로 main 의 것이 아닌 Tool Tuning 이
 * rebase 로 Branch 에 적용되지도 않는다 — fork 지점이 든 Tool Tuning 을 지우는 것은 Branch 자신의 편집뿐이다.
 *
 * Rule: CTX-I11
 */
class ToolTuningStaysOffMainTest {

    private final SlVersionDiffService diffService = mock(SlVersionDiffService.class);
    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private final PrSelectedEntryRepository selections = mock(PrSelectedEntryRepository.class);
    private SlMergeCheckService mergeCheck;

    private final LayerVersion branch = version("tune-1", 2L, LayerVersionStatus.ACTIVE);
    private final LayerVersion main = version("main", 1L, LayerVersionStatus.ACTIVE);

    @BeforeEach
    void setUp() {
        mergeCheck = new SlMergeCheckService(versions, selections, diffService,
                null, null, null, null);
    }

    private static LayerVersion version(String branchName, long id, LayerVersionStatus status) {
        LayerVersion v = LayerVersion.builder().branchName(branchName).status(status).universeId(1L).build();
        ReflectionTestUtils.setField(v, "versionId", id);
        return v;
    }

    private static DiffEntry entry(DiffCategory category, String name) {
        return DiffEntry.builder().category(category).name(name).status(DiffStatus.ADDED).build();
    }

    @Test
    void mergeDiffDropsToolTuningAndRemembersItsKeys() {
        SlDiffResult shown = SlDiffResult.builder()
                .entries(List.of(entry(DiffCategory.TOOL_TUNING, "description:ExecuteSql"),
                        entry(DiffCategory.SETTING, "llmModelName")))
                .build();
        when(diffService.diffVersions(1L, 2L)).thenReturn(shown);

        SlDiffResult forMerge = mergeCheck.computeMergeDiff(branch, main);

        assertThat(forMerge.getEntries()).extracting(e -> e.getCategory()).containsExactly(DiffCategory.SETTING);
        assertThat(forMerge.getSummary().getAdded()).isEqualTo(1);
        assertThat(forMerge.getUnmergeableKeys()).containsExactly("tool_tuning:description:ExecuteSql");
        // 화면이 쓰는 원본 diff 는 그대로 — 보이되 선택 불가라는 선은 merge 쪽이 긋는다.
        assertThat(shown.getEntries()).hasSize(2);
    }

    @Test
    void mergeDiffWithoutToolTuningIsTheSameObject() {
        SlDiffResult plain = SlDiffResult.builder().entries(List.of(entry(DiffCategory.SETTING, "llmModelName"))).build();
        when(diffService.diffVersions(1L, 2L)).thenReturn(plain);

        assertThat(mergeCheck.computeMergeDiff(branch, main)).isSameAs(plain);
    }

    @Test
    void mainAdvanceDiffDoesNotDeleteToolTuningInheritedFromTheForkPoint() {
        // fork 지점이 다른 Branch(3) — 그 Tool Tuning 은 main 에 없으니 diff(fork 지점, main) 에 DELETED 로 나온다.
        LayerVersion forked = version("tune-2", 4L, LayerVersionStatus.ACTIVE);
        ReflectionTestUtils.setField(forked, "sourceVersionId", 3L);
        when(versions.existsById(3L)).thenReturn(true);
        DiffEntry inherited = DiffEntry.builder().category(DiffCategory.TOOL_TUNING).name("description:ExecuteSql")
                .status(DiffStatus.DELETED).build();
        DiffEntry setting = DiffEntry.builder().category(DiffCategory.SETTING).name("llmModelName")
                .status(DiffStatus.MODIFIED).build();
        when(diffService.diffVersions(3L, 1L)).thenReturn(SlDiffResult.builder().entries(List.of(inherited, setting)).build());

        SlDiffResult mainAdvance = mergeCheck.computeMainAdvanceDiff(forked, main);

        assertThat(mainAdvance.getEntries()).extracting(e -> e.getCategory()).containsExactly(DiffCategory.SETTING);
    }

    @Test
    void pullRequestCannotCarryAToolTuningItem() {
        when(versions.findById(2L)).thenReturn(Optional.of(branch));
        SlPullRequestService pullRequests = new SlPullRequestService(versions, selections,
                mock(SlMergeService.class), mergeCheck, mock(SlReviewService.class), mock(SlVersionQueryService.class),
                mock(SemanticTableRepository.class));

        assertThatThrownBy(() -> pullRequests.openPullRequest(2L, "title", null,
                List.of("setting:llmModelName", "tool_tuning:description:ExecuteSql")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Tool Tuning");
        verify(selections, never()).save(any());
    }
}
