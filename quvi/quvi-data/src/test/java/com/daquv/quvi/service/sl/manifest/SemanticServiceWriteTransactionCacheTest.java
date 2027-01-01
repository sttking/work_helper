package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.dto.setting.Setting;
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

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-23, Semantic Layer merge 에 Element 숨김·삭제가 섞이면 새 main 이 diff 적용 전
 *          manifest 로 캐시되어, 머지 뒤 모든 질문이 머지가 빠진 main 을 봤다(#2341). merge 트랜잭션 안에서
 *          읽은 main manifest 는 커밋 뒤의 읽기에 재사용되지 않아야 한다.
 */
class SemanticServiceWriteTransactionCacheTest {

    private static final Long NEW_MAIN = 40L;
    private static final String USER = "operator";

    private final AtomicInteger serialized = new AtomicInteger();
    private SemanticService semanticService;

    @BeforeEach
    void setUp() {
        SlVersionSerializer serializer = mock(SlVersionSerializer.class);
        when(serializer.serializeToJson(anyLong()))
                .thenAnswer(inv -> "{\"n\":" + serialized.incrementAndGet() + "}");

        LayerVersion main = mock(LayerVersion.class);
        when(main.getBranchName()).thenReturn(LayerVersion.MAIN_BRANCH_NAME);
        when(main.getVersionId()).thenReturn(NEW_MAIN);

        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(NEW_MAIN)).thenReturn(Optional.of(main));
        when(versions.findByUniverseIdAndBranchNameAndStatus(1L, LayerVersion.MAIN_BRANCH_NAME,
                LayerVersionStatus.ACTIVE)).thenReturn(Optional.of(main));

        Setting setting = mock(Setting.class);
        when(setting.getUniverseId()).thenReturn(1L);
        SettingService settings = mock(SettingService.class);
        when(settings.loadSetting(USER)).thenReturn(setting);

        semanticService = new SemanticService(settings, serializer,
                mock(SemanticTableRepository.class), mock(SemanticColumnRepository.class),
                mock(SemanticExpressionRepository.class), versions, mock(ColumnDescriptionHelper.class),
                new ActiveMainManifestCache(), null);
    }

    @AfterEach
    void leaveTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
    }

    private static void enterWriteTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
    }

    @Test
    @DisplayName("merge 도중 versionId 로 읽은 새 main 은 커밋 뒤 읽기에 재사용되지 않는다")
    void mainReadByVersionIdInsideWriteTransactionIsNotCached() {
        enterWriteTransaction();
        String duringMerge = semanticService.findSemanticLayerJsonByVersionId(NEW_MAIN);
        leaveTransaction();

        String afterCommit = semanticService.findSemanticLayerJsonByVersionId(NEW_MAIN);

        assertThat(afterCommit).isNotEqualTo(duringMerge);
    }

    @Test
    @DisplayName("merge 도중 active main 으로 읽은 새 main 은 커밋 뒤 읽기에 재사용되지 않는다")
    void activeMainReadInsideWriteTransactionIsNotCached() {
        enterWriteTransaction();
        String duringMerge = semanticService.findActiveMainSemanticLayerJson(USER);
        leaveTransaction();

        String afterCommit = semanticService.findActiveMainSemanticLayerJson(USER);

        assertThat(afterCommit).isNotEqualTo(duringMerge);
    }

    @Test
    @DisplayName("읽기 전용 트랜잭션의 main 읽기는 여전히 캐시를 탄다")
    void readOnlyTransactionStillUsesCache() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);

        semanticService.findSemanticLayerJsonByVersionId(NEW_MAIN);
        semanticService.findActiveMainSemanticLayerJson(USER);

        assertThat(serialized).hasValue(1);
    }
}
