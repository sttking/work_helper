package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Purpose: incident — 2026-07-07 connection schema 변경 후 실행 SQL 이 stale schema 로 붙던 회귀.
 * updateConnection 이 BigQuery 캐시만 evict 하고 JDBC DataSource 풀(JdbcTemplateResolver / Query Guard
 * execute·explain 팩토리)은 evict 하지 않아, 캐시된 풀에 baked-in 된 옛 search_path/USE 로 계속
 * 붙었다. update 경로가 모든 connection 풀 캐시를 evict 함을 잠근다. (introspection 은 schema 를
 * 명시 쿼리 파라미터로 넘겨 정상이라 "import 는 되는데 SQL 만 stale" 비대칭이 관측됐다.)
 * main commit 의 manifest 캐시도 연결의 dialect·schema 를 실어 같은 자리에서 비워져야 한다.
 *
 * Rule: DB-C2, DB-I8, SL-I51
 */
@ExtendWith(MockitoExtension.class)
class DbSourceServicePoolEvictionTest {

    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SettingService settingService;
    @Mock private BigQueryService bigQueryService;
    @Mock private UniverseService universeService;
    @Mock private JdbcTemplateResolver jdbcTemplateResolver;
    @Mock private ObjectProvider<QueryGuardExecuteDataSourceFactory> queryGuardExecuteDataSourceFactoryProvider;

    private final ActiveMainManifestCache manifestCache = new ActiveMainManifestCache();
    private DbSourceService service;

    @BeforeEach
    void setUp() {
        // ObjectProvider 들이 erasure 로 동일 raw type 이라 @InjectMocks 가 오배선할 수 있어 수동 주입.
        service = new DbSourceService(dbConnectionRepository, mock(CheckpointVersionService.class),
                settingService, bigQueryService, mock(SalesforceService.class), universeService, jdbcTemplateResolver,
                queryGuardExecuteDataSourceFactoryProvider,
                manifestCache, mock(ExecuteAsSettingService.class),
                mock(WriteSettingService.class));
    }

    @Test
    @DisplayName("connection 수정 시 JDBC/BigQuery/Query Guard 풀 캐시를 모두 evict 한다")
    void updateConnectionEvictsAllPoolCaches() {
        // Given: 기존 connection 이 존재하고, 스키마를 바꾼 수정본이 들어온다.
        Long connectionId = ConnectionFixtures.createPostgresConnection().getId();
        DbSource existing = ConnectionFixtures.createPostgresConnection();
        DbSource updated = ConnectionFixtures.createPostgresConnection();
        updated.setSchemaName("new_schema");

        given(dbConnectionRepository.findById(connectionId)).willReturn(Optional.of(existing));
        given(dbConnectionRepository.save(any(DbSource.class))).willAnswer(inv -> inv.getArgument(0));
        given(settingService.universeIdOf(anyString())).willReturn(null);

        // Query Guard 팩토리는 ObjectProvider.ifAvailable 로 참조 — consumer 를 실제 factory 로 호출하도록 스텁.
        QueryGuardExecuteDataSourceFactory execFactory = mock(QueryGuardExecuteDataSourceFactory.class);
        doAnswer(inv -> {
            inv.<Consumer<QueryGuardExecuteDataSourceFactory>>getArgument(0).accept(execFactory);
            return null;
        }).when(queryGuardExecuteDataSourceFactoryProvider).ifAvailable(any());

        // When
        service.updateConnection("user-1", connectionId, updated);

        // Then: SQL 실행 풀(JdbcTemplateResolver) + BigQuery + Query Guard execute 풀 모두 evict.
        verify(jdbcTemplateResolver).evictCache(connectionId);
        verify(bigQueryService).evictCache(connectionId);
        verify(execFactory).evict(connectionId);
    }

    @Test
    @DisplayName("connection 수정 시 main manifest 캐시도 비워 새 schema 로 다시 직렬화된다")
    void updateConnectionDropsCachedMainManifest() {
        Long connectionId = ConnectionFixtures.createPostgresConnection().getId();
        DbSource updated = ConnectionFixtures.createPostgresConnection();
        updated.setSchemaName("new_schema");
        given(dbConnectionRepository.findById(connectionId))
                .willReturn(Optional.of(ConnectionFixtures.createPostgresConnection()));
        given(dbConnectionRepository.save(any(DbSource.class))).willAnswer(inv -> inv.getArgument(0));
        given(settingService.universeIdOf(anyString())).willReturn(null);
        manifestCache.getOrLoad(10L, "fp", () -> "{\"schema\":\"old_schema\"}");

        service.updateConnection("user-1", connectionId, updated);

        assertThat(manifestCache.getOrLoad(10L, "fp", () -> "{\"schema\":\"new_schema\"}"))
                .contains("new_schema");
    }
}
