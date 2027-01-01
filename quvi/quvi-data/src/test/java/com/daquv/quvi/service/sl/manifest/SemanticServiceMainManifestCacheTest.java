package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.SlVersionSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — main commit 의 manifest 는 versionId 로 지목해 읽어도 process 에서 한 번만 직렬화되고
 *          main 인지도 한 번만 묻는다. branch 의 manifest 는 같은 id 아래서 편집되므로 읽을 때마다 다시 직렬화된다.
 *
 * Rule: SL-I51, SV-C7
 */
class SemanticServiceMainManifestCacheTest {

    private static final Long MAIN = 10L;
    private static final Long BRANCH = 11L;

    private final AtomicInteger serialized = new AtomicInteger();
    private final AtomicInteger versionLookups = new AtomicInteger();
    private SemanticService semanticService;

    @BeforeEach
    void setUp() {
        SlVersionSerializer serializer = mock(SlVersionSerializer.class);
        when(serializer.serializeToJson(anyLong()))
                .thenAnswer(inv -> "{\"n\":" + serialized.incrementAndGet() + "}");

        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(MAIN)).thenAnswer(inv -> {
            versionLookups.incrementAndGet();
            return Optional.of(version(LayerVersion.MAIN_BRANCH_NAME));
        });
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version("feature")));

        semanticService = new SemanticService(mock(SettingService.class), serializer,
                mock(SemanticTableRepository.class), mock(SemanticColumnRepository.class),
                mock(SemanticExpressionRepository.class), versions, mock(ColumnDescriptionHelper.class),
                new ActiveMainManifestCache(), null);
    }

    private static LayerVersion version(String branchName) {
        return LayerVersion.builder().universeId(1L).version(1).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build();
    }

    @Test
    @DisplayName("main commit 은 몇 번을 읽어도 직렬화가 한 번이다")
    void mainCommitIsSerializedOnce() {
        for (int i = 0; i < 5; i++) {
            semanticService.findSemanticLayerJsonByVersionId(MAIN);
        }

        assertThat(serialized).hasValue(1);
    }

    @Test
    @DisplayName("캐시에 있는 main 은 main 인지 다시 묻지 않는다 — hit 마다 version 조회를 치르지 않는다")
    void cachedMainSkipsVersionLookup() {
        for (int i = 0; i < 5; i++) {
            semanticService.findSemanticLayerJsonByVersionId(MAIN);
        }

        assertThat(versionLookups).hasValue(1);
    }

    @Test
    @DisplayName("branch 는 읽을 때마다 다시 직렬화해 편집이 바로 보인다")
    void branchIsSerializedOnEveryRead() {
        String first = semanticService.findSemanticLayerJsonByVersionId(BRANCH);
        String second = semanticService.findSemanticLayerJsonByVersionId(BRANCH);

        assertThat(second).isNotEqualTo(first);
        assertThat(serialized).hasValue(2);
    }
}
