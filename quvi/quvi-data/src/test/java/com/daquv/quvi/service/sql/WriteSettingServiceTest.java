package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.universe.UniverseService;

/**
 * Purpose: invariant — 쓰기는 한 트랜잭션으로 돌릴 수 없는 transport(위임 · BigQuery · Salesforce)와 파일 기반 데이터 소스에서 켜지지 않고 끄는 것은 언제나 된다. 켜진 DB Source 를 켤
 * 수 없는 모습으로 바꾸는 수정은 저장되지 않는다. 실행 경로가 묻는 열림은 닫힘으로 실패한다 — 없는·비활성 DB Source, 꺼진 설정, 읽지
 * 못한 설정은 열지 않는다. 다른 instance 가 바꾼 설정도 다음 문장부터 보인다.
 *
 * Rule: DB-C10
 */
class WriteSettingServiceTest {

    // 저장된 DB Source 행 — 다른 instance 가 쓴 것도 여기 보인다.
    private final Map<Long, DbSource> rows = new HashMap<>();
    private final DbSourceRepository repository = mock(DbSourceRepository.class);
    private final WriteSettingService service = new WriteSettingService(repository,
            mock(CheckpointVersionService.class));

    @BeforeEach
    void setUp() {
        lenient().when(repository.findById(any()))
                .thenAnswer(inv -> Optional.ofNullable(rows.get((Long) inv.getArgument(0))));
        lenient().when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private DbSource stored(DbType type, ConnectionType transport) {
        DbSource row = ConnectionFixtures.createPostgresConnection();
        row.setDbType(type);
        row.setConnectionType(transport);
        rows.put(row.getId(), row);
        return row;
    }

    static Stream<Arguments> cannotWrite() {
        return Stream.of(
                Arguments.of(DbType.POSTGRESQL, ConnectionType.PROXY, "PROXY"),
                Arguments.of(DbType.BIGQUERY, ConnectionType.JDBC, "BigQuery"),
                Arguments.of(DbType.SALESFORCE, ConnectionType.JDBC, "Salesforce"),
                Arguments.of(DbType.DUCKDB, ConnectionType.JDBC, "파일 기반"),
                Arguments.of(DbType.SQLITE, ConnectionType.JDBC, "파일 기반"));
    }

    @ParameterizedTest
    @MethodSource("cannotWrite")
    @DisplayName("위임 · BigQuery · Salesforce 연결과 파일 기반 데이터 소스는 켜지지 않고 꺼진 채 남는다 — 끄는 것은 된다")
    void delegatedOrFileBasedIsRefusedAndOffIsAlwaysAllowed(DbType type, ConnectionType transport, String reason) {
        DbSource row = stored(type, transport);

        assertThatThrownBy(() -> service.save(row.getId(), true)).isInstanceOf(BusinessException.class)
                .hasMessageContaining(reason);
        assertThat(service.current(row.getId())).isFalse();
        assertThatCode(() -> service.save(row.getId(), false)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("직결 DB Source 는 켜지고, 켜진 설정은 다음 문장부터 열린다")
    void directDbSourceTurnsOnAndOpens() {
        DbSource row = stored(DbType.POSTGRESQL, ConnectionType.JDBC);

        service.save(row.getId(), true);

        assertThat(service.current(row.getId())).isTrue();
        assertThat(service.opens(row.getId())).isTrue();
    }

    @Test
    @DisplayName("다른 instance 가 끈 설정은 이 instance 의 다음 물음에서 닫힌다")
    void aSettingTurnedOffElsewhereClosesOnTheNextAsk() {
        DbSource row = stored(DbType.POSTGRESQL, ConnectionType.JDBC);
        service.save(row.getId(), true);

        row.applyWrites(false);

        assertThat(service.opens(row.getId())).isFalse();
    }

    @Test
    @DisplayName("없는 DB Source · 꺼진 설정 · 비활성 DB Source 는 열리지 않는다")
    void unknownOffOrInactiveDoesNotOpen() {
        DbSource row = stored(DbType.POSTGRESQL, ConnectionType.JDBC);

        assertThat(service.opens(null)).isFalse();
        assertThat(service.opens(999L)).isFalse();
        assertThat(service.opens(row.getId())).isFalse();

        service.save(row.getId(), true);
        row.setStatus(DbSource.STATUS_DEACTIVE);
        assertThat(service.opens(row.getId())).isFalse();
    }

    @Test
    @DisplayName("설정을 읽지 못하면 쓰기를 열지 않는다")
    void anUnreadableSettingDoesNotOpen() {
        when(repository.findById(7L)).thenThrow(new IllegalStateException("store down"));

        assertThat(service.opens(7L)).isFalse();
    }

    @Test
    @DisplayName("켜진 채로 남은 행이 켤 수 없는 모습이면 열지 않는다")
    void anOnRowThatCannotWriteDoesNotOpen() {
        DbSource row = stored(DbType.POSTGRESQL, ConnectionType.JDBC);
        service.save(row.getId(), true);

        row.setConnectionType(ConnectionType.PROXY);

        assertThat(service.opens(row.getId())).isFalse();
    }

    static Stream<Arguments> strandingEdits() {
        return Stream.of(
                Arguments.of(DbType.POSTGRESQL, ConnectionType.PROXY),
                Arguments.of(DbType.BIGQUERY, ConnectionType.JDBC),
                Arguments.of(DbType.DUCKDB, ConnectionType.JDBC));
    }

    @ParameterizedTest
    @MethodSource("strandingEdits")
    @DisplayName("켜진 DB Source 를 켤 수 없는 모습으로 바꾸는 수정은 거부되고, 꺼져 있으면 같은 수정이 저장된다")
    @SuppressWarnings("unchecked")
    void editThatStrandsAnOnSettingIsRejected(DbType type, ConnectionType transport) {
        DbSource row = stored(DbType.POSTGRESQL, ConnectionType.JDBC);
        DbSourceService dbSources = new DbSourceService(repository, mock(CheckpointVersionService.class),
                mock(SettingService.class), mock(BigQueryService.class), mock(SalesforceService.class),
                mock(UniverseService.class), mock(JdbcTemplateResolver.class),
                (ObjectProvider<QueryGuardExecuteDataSourceFactory>) mock(ObjectProvider.class),
                new ActiveMainManifestCache(), mock(ExecuteAsSettingService.class), service);
        DbSource edited = ConnectionFixtures.createPostgresConnection();
        edited.setDbType(type);
        edited.setConnectionType(transport);
        service.save(row.getId(), true);

        assertThatThrownBy(() -> dbSources.updateConnection("op", row.getId(), edited))
                .isInstanceOf(BusinessException.class).hasMessageContaining("쓰기를 먼저 끄십시오");
        assertThat(service.current(row.getId())).isTrue();

        service.save(row.getId(), false);
        assertThatCode(() -> dbSources.updateConnection("op", row.getId(), edited)).doesNotThrowAnyException();
        assertThat(row.getConnectionType()).isEqualTo(transport);
    }
}
