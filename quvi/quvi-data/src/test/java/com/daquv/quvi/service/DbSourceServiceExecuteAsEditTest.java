package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.migration.boot.TextStoreOwnedColumnsMigration;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Execute as subject 가 켜진 DB Source 를 켤 수 없는 조합(위임·BigQuery·전환 문장이 없는
 * 방언)으로 바꾸는 수정은 저장 시점에 거부된다. 꺼져 있으면 같은 수정이 그대로 저장된다.
 *
 * Rule: DB-A9, DB-C6
 */
class DbSourceServiceExecuteAsEditTest {

    private final DbSourceRepository repository = mock(DbSourceRepository.class);
    private ExecuteAsSettingService executeAs;
    private DbSourceService service;
    private DbSource stored;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        executeAs = new ExecuteAsSettingService(mock(DesignatedOperator.class), repository,
                mock(CheckpointVersionService.class), mock(TextStoreOwnedColumnsMigration.class));
        service = new DbSourceService(repository, mock(CheckpointVersionService.class), mock(SettingService.class),
                mock(BigQueryService.class), mock(SalesforceService.class), mock(UniverseService.class), mock(JdbcTemplateResolver.class),
                (ObjectProvider<QueryGuardExecuteDataSourceFactory>) mock(ObjectProvider.class),
                new ActiveMainManifestCache(), executeAs, mock(WriteSettingService.class));

        stored = ConnectionFixtures.createPostgresConnection();
        when(repository.findById(stored.getId())).thenReturn(Optional.of(stored));
        lenient().when(repository.save(any(DbSource.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    static Stream<Arguments> strandingEdits() {
        return Stream.of(
                Arguments.of(DbType.POSTGRESQL, ConnectionType.PROXY),
                Arguments.of(DbType.BIGQUERY, ConnectionType.JDBC),
                Arguments.of(DbType.DUCKDB, ConnectionType.JDBC));
    }

    private DbSource edit(DbType type, ConnectionType transport) {
        DbSource edited = ConnectionFixtures.createPostgresConnection();
        edited.setDbType(type);
        edited.setConnectionType(transport);
        return edited;
    }

    @ParameterizedTest
    @MethodSource("strandingEdits")
    @DisplayName("켜진 DB Source 를 켤 수 없는 조합으로 바꾸는 수정은 거부되고, 설정은 켜진 채 남는다")
    void editThatStrandsAnEnabledSettingIsRejected(DbType type, ConnectionType transport) {
        executeAs.save(stored, new ExecuteAsSettingDto(true, "{{userId}}", false));

        assertThatThrownBy(() -> service.updateConnection("op", stored.getId(), edit(type, transport)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Execute as subject 를 먼저 끄십시오");
        assertThat(executeAs.current(stored.getId()).isEnabled()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("strandingEdits")
    @DisplayName("꺼진 DB Source 는 같은 수정이 그대로 저장된다")
    void sameEditIsSavedWhenTheSettingIsOff(DbType type, ConnectionType transport) {
        assertThatCode(() -> service.updateConnection("op", stored.getId(), edit(type, transport)))
                .doesNotThrowAnyException();
        assertThat(stored.getDbType()).isEqualTo(type);
    }

    @ParameterizedTest
    @MethodSource("strandingEdits")
    @DisplayName("설정을 읽을 수 없으면 켜져 있을 수 있는 것으로 보고 같은 수정을 거부한다")
    void unreadableSettingIsNotReadAsOff(DbType type, ConnectionType transport) {
        // 옛 저장 모양에서 읽을 수 없던 설정이 옮겨진 모습 — 켜짐, 서식 없음.
        stored.applyExecuteAs(true, null, false);

        assertThatThrownBy(() -> service.updateConnection("op", stored.getId(), edit(type, transport)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("읽을 수 없습니다");
    }
}
