package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 등록은 새 DbSource 하나만 만든다: 실려 온 id 로 기존 DbSource 를 덮지 않고, Universe 도 얹지 않는다.
 * Universe 는 조립으로만 태어난다. DbSource 생성이 Universe 를 얹으면, 그 DbSource 를 포함해 조립한
 * 두 번째 Universe 가 서는 순간 첫 번째는 아무도 안 쓰는데 소스를 더할 수도 없는 죽은 Universe 로 남는다.
 *
 * Rule: DB-A6, DB-C1, SV-I7
 */
@ExtendWith(MockitoExtension.class)
class ConnectionCreationDoesNotBirthUniverseTest {

    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SettingService settingService;
    @Mock private BigQueryService bigQueryService;
    @Mock private UniverseService universeService;
    @Mock private JdbcTemplateResolver jdbcTemplateResolver;
    @Mock private ObjectProvider<QueryGuardExecuteDataSourceFactory> queryGuardExecuteDataSourceFactoryProvider;

    private DbSourceService service;

    @BeforeEach
    void setUp() {
        service = new DbSourceService(dbConnectionRepository, mock(CheckpointVersionService.class),
                settingService, bigQueryService, mock(SalesforceService.class), universeService, jdbcTemplateResolver,
                queryGuardExecuteDataSourceFactoryProvider,
                new ActiveMainManifestCache(), mock(ExecuteAsSettingService.class),
                mock(WriteSettingService.class));
    }

    @Test
    void createConnection_leavesTheConnectionUnassembled() {
        when(dbConnectionRepository.save(any(DbSource.class))).thenAnswer(inv -> inv.getArgument(0));

        service.createConnection(DbSource.builder()
                .dbType(DbType.POSTGRESQL)
                .host("db.internal")
                .port(5432)
                .databaseName("sales")
                .build());

        verify(universeService, never()).bindDbSource(any(), any());
        verifyNoInteractions(settingService);
    }

    @Test
    void createConnection_withAnExistingId_makesANewRowInsteadOfRewritingThatOne() {
        List<Long> savedIds = new ArrayList<>();
        when(dbConnectionRepository.save(any(DbSource.class))).thenAnswer(inv -> {
            DbSource row = inv.getArgument(0);
            savedIds.add(row.getId());
            return row;
        });

        service.createConnection(DbSource.builder()
                .id(7L)
                .dbType(DbType.POSTGRESQL)
                .host("db.internal")
                .port(5432)
                .databaseName("sales")
                .build());

        assertThat(savedIds).as("id 가 실린 채 저장되면 그 DbSource 에 병합된다").containsExactly((Long) null);
    }
}
