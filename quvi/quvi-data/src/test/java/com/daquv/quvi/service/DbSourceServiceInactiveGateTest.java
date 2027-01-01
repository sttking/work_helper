package com.daquv.quvi.service;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

/**
 * Purpose: invariant — 비활성 DbSource 는 질의를 처리하지 않는다. 그리고 그 거절은 "DbSource 가
 * 없다"거나 "붙는 데 실패했다"와 <b>구분되는</b> 신호여야 한다 — 셋은 운영자가 서로 다르게 대응해야 하는
 * 상태라 같은 코드로 뭉개지면 원인을 가릴 수 없다.
 *
 * <p>"비활성 소스를 새로 고를 수 없다" 쪽은 {@code UniverseAssemblyTest} 가 잠근다 — 고르는 행위가
 * Universe 선택으로 옮겨갔다.
 *
 * <p>status 가 비어 있는 DbSource 는 활성으로 읽는다. 빈 값은 운영자의 결정이 아니라 값의 부재이고,
 * 이 규칙이 없으면 값이 비어버린 옛 행이 게이트 도입과 동시에 질의 중단을 맞는다.
 *
 * <p>turn 의 기본 좌표 해석은 status 를 보지 않는다 — 소스가 하나든 여럿이든 같은 답이고, 거절은 연결을
 * 여는 지점이 한다. 해석이 던지면 소스가 하나뿐인 Universe 에서만 운영 채널이 기동조차 못 한다.
 *
 * Rule: DB-A5, DB-C2, DB-C3, DB-I6, DB-I7, UNI-A5
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DbSourceServiceInactiveGateTest {

    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SettingService settingService;
    @Mock private BigQueryService bigQueryService;
    @Mock private SalesforceService salesforceService;
    @Mock private SlVersionService slVersionService;
    @Mock private UniverseService universeService;
    @Mock private JdbcTemplateResolver jdbcTemplateResolver;
    @Mock private ObjectProvider<QueryGuardExecuteDataSourceFactory> queryGuardExecuteDataSourceFactoryProvider;
    @Mock private ActiveMainManifestCache activeMainManifestCache;
    @Mock private ExecuteAsSettingService executeAsSettingService;
    @Mock private WriteSettingService writeSettingService;

    @Mock
    private CheckpointVersionService versions;

    @InjectMocks
    private DbSourceService service;

    private static DbSource connectionWithStatus(String status) {
        DbSource conn = ConnectionFixtures.createPostgresConnection();
        conn.setStatus(status);
        return conn;
    }

    /** 그 DbSource 를 감싼 Universe — anchor 는 이제 DbSource 가 아니라 이것이다. */
    private static Long universeOf(DbSource conn) {
        return conn.getId() + 900_000L;
    }

    private void mapToUser(DbSource conn) {
        lenient().when(universeService.findSoleDbConnectionForUniverse(universeOf(conn)))
                .thenReturn(Optional.of(conn));
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(universeOf(conn));
    }

    // ── 실행 경로 ──

    @Test
    @DisplayName("이미 매핑된 사용자라도 연결이 비활성이면 실행 해석이 거절된다")
    void inactiveConnectionIsNotResolvedForExecution() {
        mapToUser(connectionWithStatus(DbSource.STATUS_DEACTIVE));

        assertThatThrownBy(() -> service.getActiveDbSourceByUserId("user-1"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("message", ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage())
                .hasFieldOrPropertyWithValue("httpStatus", ExceptionMessage.DB_CONNECTION_INACTIVE.getHttpStatus());
    }

    @Test
    @DisplayName("비활성 거절은 '연결 없음'(빈 결과)과 구분된다")
    void inactiveIsDistinguishableFromUnmapped() {
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(null);

        // 매핑이 아예 없으면 던지지 않는다 — 호출자가 자기 문구로 처리할 수 있어야 한다.
        assertThat(service.getActiveDbSourceByUserId("user-1")).isEmpty();
    }

    @Test
    @DisplayName("좌표 전용 해석은 status 를 보지 않는다 — 캐시 정리·domain 대조가 비활성에서도 같은 답이어야 한다")
    void identityLookupIgnoresStatus() {
        mapToUser(connectionWithStatus(DbSource.STATUS_DEACTIVE));

        assertThat(service.getDbSourceByUserId("user-1"))
                .as("좌표만 필요한 호출자까지 막으면 비활성 연결의 뒷정리가 불가능해진다")
                .isPresent();
    }

    @Test
    @DisplayName("기본 좌표 해석은 소스가 하나뿐이고 비활성이어도 던지지 않는다 — 여럿일 때의 첫 소스와 같은 대우")
    void defaultCoordinateIgnoresStatusInSingleSourceUniverse() {
        DbSource inactive = connectionWithStatus(DbSource.STATUS_DEACTIVE);
        mapToUser(inactive);

        assertThat(service.defaultDbSourceForTurn("user-1", universeOf(inactive)))
                .as("여기서 던지면 DbSource 를 읽지도 않는 운영 채널의 turn 이 통째로 막힌다")
                .contains(inactive);
    }

    @Test
    @DisplayName("기본 좌표 해석은 여러 소스 중 첫 소스가 비활성이어도 다음 활성 소스로 건너뛰지 않는다")
    void defaultCoordinateDoesNotSkipToNextLiveSource() {
        DbSource inactiveFirst = connectionWithStatus(DbSource.STATUS_DEACTIVE);
        Long universeId = universeOf(inactiveFirst);
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(universeId);
        lenient().when(universeService.findSoleDbConnectionForUniverse(universeId)).thenReturn(Optional.empty());
        lenient().when(universeService.defaultDbConnectionForUniverse(universeId))
                .thenReturn(Optional.of(inactiveFirst));

        assertThat(service.defaultDbSourceForTurn("user-1", universeId))
                .as("다음 살아 있는 소스로 넘어가면 다른 소스의 답이 실패처럼 보이지 않고 나온다")
                .contains(inactiveFirst);
    }

    @Test
    @DisplayName("기본 좌표 해석은 넘겨받은 Universe 에서 푼다 — 사용자의 지금 Universe 로 새지 않는다")
    void defaultCoordinateResolvesInGivenUniverse() {
        DbSource current = connectionWithStatus(DbSource.STATUS_ACTIVE);
        mapToUser(current);
        DbSource given = connectionWithStatus(DbSource.STATUS_ACTIVE);
        given.setId(current.getId() + 1);
        lenient().when(universeService.findSoleDbConnectionForUniverse(universeOf(given)))
                .thenReturn(Optional.of(given));

        assertThat(service.defaultDbSourceForTurn("user-1", universeOf(given)))
                .as("재개 turn 의 Universe·Branch 는 옛 범위인데 DbSource 만 새 범위를 가리키게 된다")
                .contains(given);
    }

    // ── 빈 status ──

    @ParameterizedTest(name = "status=[{0}] 는 활성으로 읽는다")
    @NullSource
    @ValueSource(strings = {"", "   ", "ACTIVE", "active"})
    void blankOrActiveStatusCountsAsActive(String status) {
        assertThat(connectionWithStatus(status).isActive()).isTrue();
    }

    @ParameterizedTest(name = "status=[{0}] 는 비활성으로 읽는다")
    @ValueSource(strings = {"DEACTIVE", "deactive", "SUSPENDED"})
    void anyNonActiveValueCountsAsInactive(String status) {
        assertThat(connectionWithStatus(status).isActive()).isFalse();
    }

    @Test
    @DisplayName("목록 필터와 실행 판정이 같은 답을 낸다 — 화면에서 사라진 연결로 질의가 나가지 않는다")
    void listFilterAgreesWithExecutionGate() {
        DbSource active = connectionWithStatus(DbSource.STATUS_ACTIVE);
        DbSource blank = connectionWithStatus("  ");
        blank.setId(2L);
        DbSource inactive = connectionWithStatus(DbSource.STATUS_DEACTIVE);
        inactive.setId(3L);
        lenient().when(dbConnectionRepository.findAll())
                .thenReturn(List.of(active, blank, inactive));
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(null);

        assertThat(service.getActiveConnections("user-1"))
                .extracting("id")
                .containsExactly(active.getId(), 2L);
        assertThat(service.getConnections("user-1"))
                .as("전체 목록은 비활성도 보여야 한다 — 되살릴 수 있는 유일한 표면이다")
                .hasSize(3);
    }

    // ── 부분 갱신이 status 를 지우지 않는다 ──

    @Test
    @DisplayName("status 를 싣지 않은 부분 갱신은 기존 status 를 보존한다")
    void partialUpdateKeepsStatus() {
        DbSource existing = connectionWithStatus(DbSource.STATUS_DEACTIVE);
        lenient().when(dbConnectionRepository.findById(existing.getId()))
                .thenReturn(Optional.of(existing));
        lenient().when(dbConnectionRepository.save(any(DbSource.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(null);

        DbSource partial = ConnectionFixtures.createPostgresConnection();
        partial.setStatus(null);
        partial.setSchemaName("edited");

        service.updateConnection("user-1", existing.getId(), partial);

        assertThat(existing.getStatus())
                .as("접속 정보만 담은 편집이 활성 여부를 뒤집으면 안 된다")
                .isEqualTo(DbSource.STATUS_DEACTIVE);
        assertThat(existing.getSchemaName()).isEqualTo("edited");
    }

    // ── 상태 전환 ──

    @Test
    @DisplayName("비활성화는 사용자 매핑을 건드리지 않는다")
    void deactivationPreservesUserMapping() {
        DbSource conn = connectionWithStatus(DbSource.STATUS_ACTIVE);
        lenient().when(dbConnectionRepository.findById(conn.getId())).thenReturn(Optional.of(conn));
        lenient().when(dbConnectionRepository.save(any(DbSource.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(universeOf(conn));

        service.deactivateConnection("user-1", conn.getId());

        assertThat(conn.isActive()).isFalse();
        assertThat(settingService.universeIdOf("user-1"))
                .as("비활성화는 파기가 아니다 — 되살리면 있던 자리로 돌아와야 한다")
                .isEqualTo(universeOf(conn));
    }

    @Test
    @DisplayName("활성화하면 다시 실행 경로로 해석된다")
    void activationRestoresExecution() {
        DbSource conn = connectionWithStatus(DbSource.STATUS_DEACTIVE);
        mapToUser(conn);
        lenient().when(dbConnectionRepository.findById(conn.getId())).thenReturn(Optional.of(conn));
        lenient().when(dbConnectionRepository.save(any(DbSource.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        service.activateConnection("user-1", conn.getId());

        assertThat(service.getActiveDbSourceByUserId("user-1")).isPresent();
    }
}
