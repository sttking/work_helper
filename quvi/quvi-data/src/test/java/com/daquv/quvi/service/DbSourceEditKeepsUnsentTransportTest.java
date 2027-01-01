package com.daquv.quvi.service;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — DB Source 수정이 연결 방식을 보내지 않으면 저장된 방식이 그대로다. 직접 연결로 되돌리는 기본값은 등록에만
 * 있다 — 위임 DB Source 를 그 칸 없이 저장한 한 번이 조용히 직접 연결로 바꾸지 않는다. 비밀번호를 보내지 않은 수정이 접속 대상을
 * 바꾸면 저장된 비밀번호가 새 대상으로 따라가지 않도록 거절한다.
 * Rule: DB-C2
 */
class DbSourceEditKeepsUnsentTransportTest {

    @Test
    @SuppressWarnings("unchecked")
    void anEditWithoutTheTransportKeepsTheStoredOne() {
        DbSourceRepository repository = mock(DbSourceRepository.class);
        DbSource stored = ConnectionFixtures.createPostgresConnection();
        stored.setConnectionType(ConnectionType.PROXY);
        when(repository.findById(stored.getId())).thenReturn(Optional.of(stored));
        when(repository.save(any(DbSource.class))).thenAnswer(inv -> inv.getArgument(0));
        DbSourceService service = new DbSourceService(repository, mock(CheckpointVersionService.class),
                mock(SettingService.class), mock(BigQueryService.class), mock(SalesforceService.class), mock(UniverseService.class),
                mock(JdbcTemplateResolver.class),
                (ObjectProvider<QueryGuardExecuteDataSourceFactory>) mock(ObjectProvider.class),
                new ActiveMainManifestCache(), mock(ExecuteAsSettingService.class),
                mock(WriteSettingService.class));

        DbSource edit = ConnectionFixtures.createPostgresConnection();
        edit.setConnectionType(null);
        edit.setDbUserPw("****");
        service.updateConnection("op", stored.getId(), edit);

        assertThat(stored.getConnectionType()).isEqualTo(ConnectionType.PROXY);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anEditWithoutThePasswordIsRejectedWhenItsDestinationChanges() {
        DbSourceRepository repository = mock(DbSourceRepository.class);
        DbSource stored = ConnectionFixtures.createPostgresConnection();
        when(repository.findById(stored.getId())).thenReturn(Optional.of(stored));
        when(repository.save(any(DbSource.class))).thenAnswer(inv -> inv.getArgument(0));
        DbSourceService service = new DbSourceService(repository, mock(CheckpointVersionService.class),
                mock(SettingService.class), mock(BigQueryService.class), mock(SalesforceService.class), mock(UniverseService.class),
                mock(JdbcTemplateResolver.class),
                (ObjectProvider<QueryGuardExecuteDataSourceFactory>) mock(ObjectProvider.class),
                new ActiveMainManifestCache(), mock(ExecuteAsSettingService.class),
                mock(WriteSettingService.class));

        DbSource edit = ConnectionFixtures.createPostgresConnection();
        edit.setHost("elsewhere.example");
        edit.setDbUserPw("");

        assertThatThrownBy(() -> service.updateConnection("op", stored.getId(), edit))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(DbSourceService.RETYPE_PASSWORD);
    }
}
