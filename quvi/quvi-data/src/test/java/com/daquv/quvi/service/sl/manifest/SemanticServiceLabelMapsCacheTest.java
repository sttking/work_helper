package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.SlVersionSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 한 turn 이 라벨 사전을 여러 번 읽어도 main commit 의 사전은 process 에서 한 번만 만들어지고,
 *          branch 의 사전은 같은 id 아래서 element 가 편집되므로 읽을 때마다 다시 만들어진다.
 *          main 도 쓰기 트랜잭션 안에서 읽은 것은 커밋 뒤 읽기에 재사용되지 않는다(merge 도중의 새 main 은 diff 적용 전이다).
 *
 * Rule: SL-I51, SV-C7
 */
class SemanticServiceLabelMapsCacheTest {

    private static final Long MAIN = 10L;
    private static final Long BRANCH = 11L;

    private final AtomicInteger builds = new AtomicInteger();
    private final ActiveMainManifestCache cache = new ActiveMainManifestCache();
    private SemanticService semanticService;

    @BeforeEach
    void setUp() {
        SemanticTableRepository models = mock(SemanticTableRepository.class);
        when(models.findByVersionIdOrderByNameAsc(anyLong())).thenAnswer(inv -> {
            builds.incrementAndGet();
            return List.of(mock(SemanticTable.class));
        });
        SemanticColumnRepository elements = mock(SemanticColumnRepository.class);
        when(elements.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any())).thenReturn(List.of(
                SemanticColumn.builder().versionId(MAIN).tableId(100L).name("은행명").column("BNK_NM")
                        .label("은행 이름").type("varchar").visibility(ColumnVisibility.INCLUDED).build()));

        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(MAIN)).thenReturn(Optional.of(version(LayerVersion.MAIN_BRANCH_NAME)));
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version("feature")));

        semanticService = new SemanticService(mock(SettingService.class), mock(SlVersionSerializer.class),
                models, elements, mock(SemanticExpressionRepository.class), versions,
                mock(ColumnDescriptionHelper.class), cache, null);
    }

    @AfterEach
    void leaveTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
    }

    private static LayerVersion version(String branchName) {
        return LayerVersion.builder().universeId(1L).version(1).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build();
    }

    @Test
    @DisplayName("main commit 의 라벨 사전은 몇 번을 읽어도 한 번만 만든다")
    void mainCommitIsBuiltOnce() {
        for (int i = 0; i < 5; i++) {
            semanticService.findLabelMapsByVersionId(MAIN);
            semanticService.findNameLabelMapByVersionId(MAIN);
        }

        assertThat(builds).hasValue(1);
    }

    @Test
    @DisplayName("branch 는 읽을 때마다 다시 만들어 편집이 바로 보인다")
    void branchIsBuiltOnEveryRead() {
        semanticService.findLabelMapsByVersionId(BRANCH);
        semanticService.findLabelMapsByVersionId(BRANCH);

        assertThat(builds).hasValue(2);
    }

    @Test
    @DisplayName("무효화한 main 은 다음 읽기에서 다시 만든다")
    void invalidatedMainIsRebuilt() {
        semanticService.findLabelMapsByVersionId(MAIN);

        cache.invalidate(MAIN);
        semanticService.findLabelMapsByVersionId(MAIN);

        assertThat(builds).hasValue(2);
    }

    @Test
    @DisplayName("연결 수정 등으로 통째로 비우면 라벨 사전도 다시 만든다")
    void invalidateAllAlsoDropsLabelMaps() {
        semanticService.findLabelMapsByVersionId(MAIN);

        cache.invalidateAll();
        semanticService.findLabelMapsByVersionId(MAIN);

        assertThat(builds).hasValue(2);
    }

    @Test
    @DisplayName("쓰기 트랜잭션 안에서 읽은 main 은 커밋 뒤 읽기에 재사용되지 않는다")
    void mainReadInsideWriteTransactionIsNotCached() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        semanticService.findLabelMapsByVersionId(MAIN);
        leaveTransaction();

        semanticService.findLabelMapsByVersionId(MAIN);
        semanticService.findLabelMapsByVersionId(MAIN);

        assertThat(builds).hasValue(2);
    }

    @Test
    @DisplayName("읽기 전용 트랜잭션의 main 읽기는 캐시를 탄다")
    void readOnlyTransactionStillUsesCache() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);

        semanticService.findLabelMapsByVersionId(MAIN);
        semanticService.findLabelMapsByVersionId(MAIN);

        assertThat(builds).hasValue(1);
    }

    @Test
    @DisplayName("공유되는 사전은 호출자가 고칠 수 없다")
    void sharedMapsAreReadOnly() {
        SemanticService.LabelMaps maps = semanticService.findLabelMapsByVersionId(MAIN);

        assertThatThrownBy(() -> maps.byName().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> maps.byTableColumn().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
