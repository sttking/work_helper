package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.SlVersionSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — DB Source 의 접속 정보가 바뀌면 그 수정을 받지 않은 instance 도 다음 질의부터 새 값의 main manifest
 * (dialect·schema·catalog)를 낸다. 실행 경로처럼 manifest 도 만들 때의 접속 정보 지문을 품고, 다른 지문이 오면 다시 만든다.
 *
 * <p>여기서 "다른 instance" 는 {@code invalidateAll} 을 부르지 않은 cache 다 — 저장된 행만 바뀐다.
 *
 * Rule: DB-I8, SL-I51
 */
class MainManifestCrossInstanceInvalidationTest {

    private static final Long MAIN = 10L;
    private static final Long UNIVERSE_SOURCE_ID = 5L;

    private final AtomicInteger serialized = new AtomicInteger();
    private DbSource stored;
    private SemanticService semanticService;

    @BeforeEach
    void setUp() {
        stored = ConnectionFixtures.createPostgresConnection();
        stored.setSchemaName("old_schema");

        SemanticTableRepository models = mock(SemanticTableRepository.class);
        when(models.findDistinctUniverseSourceIdsByVersionId(MAIN)).thenReturn(List.of(UNIVERSE_SOURCE_ID));
        UniverseSourceRepository universeSources = mock(UniverseSourceRepository.class);
        UniverseSource binding = UniverseSource.builder()
                .universeId(1L).sourceKind(UniverseSourceKind.DB).sourceId(stored.getId()).build();
        ReflectionTestUtils.setField(binding, "universeSourceId", UNIVERSE_SOURCE_ID);
        when(universeSources.findAllById(anyIterable())).thenReturn(List.of(binding));
        DbSourceRepository connections = mock(DbSourceRepository.class);
        when(connections.findAllById(anyIterable())).thenAnswer(inv -> List.of(stored));
        SlVersionSerializer fingerprints = new SlVersionSerializer(models, mock(SemanticColumnRepository.class),
                mock(SemanticExpressionRepository.class), mock(SemanticJoinRepository.class),
                mock(SemanticAccessRuleRepository.class), mock(ColumnDescriptionHelper.class), connections,
                universeSources, mock(InformationSchemaService.class), mock(LayerVersionRepository.class));

        SlVersionSerializer serializer = mock(SlVersionSerializer.class);
        when(serializer.sourceFingerprint(anyLong())).thenAnswer(inv -> fingerprints.sourceFingerprint(inv.getArgument(0)));
        when(serializer.serializeToJson(anyLong())).thenAnswer(inv -> {
            serialized.incrementAndGet();
            return "{\"schema_name\":\"" + stored.getSchemaName() + "\"}";
        });

        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(MAIN)).thenReturn(Optional.of(LayerVersion.builder().universeId(1L).version(1)
                .branchName(LayerVersion.MAIN_BRANCH_NAME).status(LayerVersionStatus.ACTIVE).build()));

        semanticService = new SemanticService(mock(SettingService.class), serializer, models,
                mock(SemanticColumnRepository.class), mock(SemanticExpressionRepository.class), versions,
                mock(ColumnDescriptionHelper.class), new ActiveMainManifestCache(), null);
    }

    @Test
    @DisplayName("다른 instance 가 바꾼 schema 를 다음 질의가 읽는다 — 그 사이 invalidate 는 오지 않았다")
    void changedConnectionRebuildsManifestWithoutInvalidate() {
        assertThat(semanticService.findSemanticLayerJsonByVersionId(MAIN)).contains("old_schema");

        stored.setSchemaName("new_schema");

        assertThat(semanticService.findSemanticLayerJsonByVersionId(MAIN)).contains("new_schema");
        assertThat(serialized).hasValue(2);
    }

    @Test
    @DisplayName("접속 정보가 그대로면 manifest 를 다시 만들지 않는다")
    void unchangedConnectionKeepsCachedManifest() {
        semanticService.findSemanticLayerJsonByVersionId(MAIN);
        semanticService.findSemanticLayerJsonByVersionId(MAIN);

        assertThat(serialized).hasValue(1);
    }
}
