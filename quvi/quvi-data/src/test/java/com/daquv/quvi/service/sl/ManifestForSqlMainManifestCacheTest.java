package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.dto.sl.ManifestForSqlRequest;
import com.daquv.quvi.dto.sl.SemanticScope;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;

/**
 * Purpose: property — 실행 실패한 SQL 을 고치려는 클라이언트가 manifest-for-sql 을 몇 번 불러도, 같은 main commit 의
 *          manifest 는 process 에서 한 번만 직렬화된다.
 */
class ManifestForSqlMainManifestCacheTest {

    private static final String USER = "u1";
    private static final Long MAIN = 10L;

    private final AtomicInteger serialized = new AtomicInteger();
    private ManifestForSqlService service;

    @BeforeEach
    void setUp() {
        SlVersionSerializer serializer = mock(SlVersionSerializer.class);
        when(serializer.serializeToJson(anyLong())).thenAnswer(inv -> {
            serialized.incrementAndGet();
            return "{\"semantic_tables\":[{\"name\":\"Orders\",\"node_relation\":{\"alias\":\"orders\"}}],"
                    + "\"expressions\":[],\"join_graph\":{\"edges\":[]},\"saved_queries\":[]}";
        });

        LayerVersion main = LayerVersion.builder().universeId(7L).version(1)
                .branchName(LayerVersion.MAIN_BRANCH_NAME).status(LayerVersionStatus.ACTIVE).build();
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(MAIN)).thenReturn(Optional.of(main));

        SemanticService semanticService = new SemanticService(mock(SettingService.class), serializer,
                mock(SemanticTableRepository.class), mock(SemanticColumnRepository.class),
                mock(SemanticExpressionRepository.class), versions, mock(ColumnDescriptionHelper.class),
                new ActiveMainManifestCache(), null);

        SettingService settingService = mock(SettingService.class);
        Setting setting = mock(Setting.class);
        when(settingService.loadSetting(USER)).thenReturn(setting);
        when(settingService.effectiveUniverseId(setting)).thenReturn(7L);

        LayerVersion mainRow = mock(LayerVersion.class);
        when(mainRow.getVersionId()).thenReturn(MAIN);
        SlVersionService versionService = mock(SlVersionService.class);
        when(versionService.findMainVersionForUniverse(7L)).thenReturn(Optional.of(mainRow));

        EvalCaseSqlAnalyzer analyzer = mock(EvalCaseSqlAnalyzer.class);
        when(analyzer.analyze(eq(MAIN), anyString()))
                .thenReturn(AnalysisFixtures.analyzed().tables("orders").build());
        SqlTableResolver resolver = mock(SqlTableResolver.class);
        when(resolver.resolve(eq(MAIN), anySet())).thenReturn(new SqlTableResolver.Result(Set.of("Orders"), Set.of()));

        service = new ManifestForSqlService(settingService, versionService, semanticService, analyzer, resolver);
    }

    @Test
    @DisplayName("같은 main 으로 다섯 번 불러도 manifest 직렬화는 한 번이다")
    void mainManifestIsSerializedOncePerProcess() {
        for (int i = 0; i < 5; i++) {
            assertThat(service.build(USER, new ManifestForSqlRequest("SELECT * FROM orders", SemanticScope.MINIMAL))
                    .getMatchedTables()).containsExactly("Orders");
        }

        assertThat(serialized).hasValue(1);
    }
}
