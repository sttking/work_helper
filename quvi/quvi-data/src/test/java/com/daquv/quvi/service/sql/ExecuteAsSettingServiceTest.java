package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.migration.boot.TextStoreOwnedColumnsMigration;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;

/**
 * Purpose: invariant — <b>Execute as subject 은 켤 수 있는 연결이 정해져 있고 그 밖은 저장 시점에
 * 거부된다</b>, 그리고 <b>주체를 롤 이름으로 만들 수 없으면 실행하지 않는다</b>. 위임 연결·BigQuery·
 * 전환 문장이 없는 방언은 켜지지 않고, 서식에 주체 자리가 없으면 켜지지 않으며, 켜진 연결에서 빈
 * 주체·없는 사람·허용 문자 밖 이름은 거부다. 읽을 수 없는 설정은 꺼짐으로 접히지 않는다. 다른 instance 가 저장한
 * 설정도 다음 실행부터 보인다. 저장에서 보내지 않은 칸은 저장된 값을 남긴다 — 스위치를 빼고 보낸 저장은 끄지 않는다.
 *
 * Rule: DB-A9, DB-C2, DB-C6, DB-C8, SX-I10
 */
class ExecuteAsSettingServiceTest {

    // 저장된 DB Source 행 — 다른 instance 가 쓴 것도 여기 보인다.
    private final Map<Long, DbSource> rows = new HashMap<>();
    private final UserRepository users = mock(UserRepository.class);
    private final DbSourceRepository catalog = mock(DbSourceRepository.class);
    private final CheckpointVersionService versions = mock(CheckpointVersionService.class);
    private final TextStoreOwnedColumnsMigration oldPlace = mock(TextStoreOwnedColumnsMigration.class);
    private final ExecuteAsSettingService service = service();

    private ExecuteAsSettingService service() {
        lenient().when(catalog.findById(any())).thenAnswer(inv -> Optional.ofNullable(rows.get((Long) inv.getArgument(0))));
        lenient().when(catalog.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(users.findLive(any()))
                .thenAnswer(inv -> Optional.of(User.builder().userId(inv.getArgument(0)).userNm("u").build()));
        return new ExecuteAsSettingService(new DesignatedOperator(users), catalog, versions, oldPlace);
    }

    private DbSource conn(DbType type, ConnectionType transport) {
        DbSource stored = rows.computeIfAbsent(3L, id -> DbSource.builder().id(id).build());
        stored.setDbType(type);
        stored.setConnectionType(transport);
        return stored;
    }

    @Test
    @DisplayName("옛 자리에 설정이 남은 연결은 빈 컬럼을 꺼짐으로 읽지 않고 실행을 거부한다")
    void aBlankColumnWhoseSettingHasNotMovedYetRefusesInsteadOfReadingOff() {
        conn(DbType.POSTGRESQL, ConnectionType.JDBC);
        when(oldPlace.executeAsStillInOldPlace(3L)).thenReturn(true);

        assertThatThrownBy(() -> service.current(3L)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("아직 옮기지 못해");

        when(oldPlace.executeAsStillInOldPlace(3L)).thenReturn(false);
        assertThat(service.current(3L).isEnabled()).isFalse();
    }

    private DbSource stored() {
        return rows.get(3L);
    }

    private boolean storedOn() {
        return stored() != null && Boolean.TRUE.equals(stored().getExecuteAsEnabled());
    }

    // 옛 저장 모양에서 읽을 수 없던 설정이 옮겨진 모습 — 켜짐, 서식 없음.
    private void unreadable() {
        conn(DbType.POSTGRESQL, ConnectionType.JDBC).applyExecuteAs(true, null, false);
    }

    @Test
    @DisplayName("Resources Version 항목의 이름은 카탈로그 전체의 판정을 따른다 — 좌표가 겹치는 소스는 schema 로 갈린다")
    void versionItemLabelFollowsTheCatalogWideLine() {
        DbSource sales = shared(3L, "sales");
        DbSource hr = shared(4L, "hr");
        rows.put(3L, sales);
        when(catalog.findAll()).thenReturn(List.of(sales, hr));

        service.save(sales, new ExecuteAsSettingDto(true, "{{userId}}", false));

        ArgumentCaptor<VersionItem> item = ArgumentCaptor.forClass(VersionItem.class);
        verify(versions).record(item.capture(), any(), any());
        assertThat(item.getValue().label()).isEqualTo("postgresql://h:5432/db?schema=sales · Execute as subject");
    }

    private static DbSource shared(Long id, String schema) {
        return DbSource.builder().id(id).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("h").port(5432).databaseName("db").schemaName(schema).build();
    }

    @Test
    @DisplayName("칸이 없으면 꺼짐이다")
    void absentIsOff() {
        assertThat(service.current(3L).isEnabled()).isFalse();
    }

    @Test
    @DisplayName("켜서 저장하면 실행마다 그 서식으로 롤 이름을 만든다 — 소문자 변환 포함")
    void savedSettingResolvesRoleName() {
        service.save(conn(DbType.POSTGRESQL, ConnectionType.JDBC),
                new ExecuteAsSettingDto(true, "quvi_{{userId}}", true));
        assertThat(service.current(3L).isEnabled()).isTrue();
        assertThat(service.roleNameFor(conn(DbType.POSTGRESQL, ConnectionType.JDBC), "HajKim@Daquv.com"))
                .isEqualTo("quvi_hajkim@daquv.com");
    }

    @Test
    @DisplayName("다른 instance 가 켠 설정이 이 instance 의 다음 실행에 보인다")
    void settingSavedElsewhereIsSeenOnTheNextExecution() {
        conn(DbType.POSTGRESQL, ConnectionType.JDBC);
        assertThat(service.current(3L).isEnabled()).isFalse();
        stored().applyExecuteAs(true, "{{userId}}", false);

        assertThat(service.current(3L).isEnabled()).isTrue();
    }

    @Test
    @DisplayName("끄면 서식도 지워진다 — 꺼짐은 꺼짐 하나로 남는다")
    void disablingClearsTheTemplate() {
        service.save(conn(DbType.POSTGRESQL, ConnectionType.JDBC),
                new ExecuteAsSettingDto(true, "{{userId}}", false));
        service.save(conn(DbType.POSTGRESQL, ConnectionType.JDBC), new ExecuteAsSettingDto(false, null, null));
        assertThat(storedOn()).isFalse();
        assertThat(stored().getExecuteAsRoleTemplate()).isNull();
        assertThat(service.current(3L).isEnabled()).isFalse();
    }

    @Test
    @DisplayName("보내지 않은 칸은 저장된 값을 남긴다 — 본문이 없거나 스위치를 빼고 보낸 저장은 끄지 않는다")
    void unsentFieldsKeepTheStoredValue() {
        DbSource pg = conn(DbType.POSTGRESQL, ConnectionType.JDBC);
        service.save(pg, new ExecuteAsSettingDto(true, "{{userId}}", true));

        service.save(pg, null);
        assertThat(service.current(3L)).isEqualTo(new ExecuteAsSettingDto(true, "{{userId}}", true));

        service.save(pg, new ExecuteAsSettingDto(null, "quvi_{{userId}}", null));
        assertThat(service.current(3L)).isEqualTo(new ExecuteAsSettingDto(true, "quvi_{{userId}}", true));

        service.save(pg, new ExecuteAsSettingDto(false, null, null));
        assertThat(service.current(3L).isEnabled()).isFalse();
    }

    @Test
    @DisplayName("읽을 수 없는 설정 위에 스위치를 빼고 보낸 저장은 거부된다 — 켜져 있을지 모르는 것을 꺼짐으로 읽지 않는다")
    void unsentSwitchOverUnreadableSettingIsRejected() {
        unreadable();
        assertThatThrownBy(() -> service.save(conn(DbType.POSTGRESQL, ConnectionType.JDBC),
                new ExecuteAsSettingDto(null, "{{userId}}", null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("켤지 끌지");
        assertThat(storedOn()).isTrue();
        assertThat(stored().getExecuteAsRoleTemplate()).isNull();
    }

    @Test
    @DisplayName("위임(PROXY) 연결에서는 켤 수 없다 — gateway 가 이미 한다")
    void proxyCannotEnable() {
        assertThatThrownBy(() -> service.save(conn(DbType.POSTGRESQL, ConnectionType.PROXY),
                new ExecuteAsSettingDto(true, "{{userId}}", false)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("gateway");
        assertThat(storedOn()).isFalse();
    }

    @Test
    @DisplayName("BigQuery 와 전환 문장이 없는 방언에서는 켤 수 없다")
    void unsupportedDialectsCannotEnable() {
        for (DbType type : new DbType[] {DbType.BIGQUERY, DbType.DUCKDB, DbType.SQLITE, DbType.CLICKHOUSE, DbType.CUBRID}) {
            assertThatThrownBy(() -> service.save(conn(type, ConnectionType.JDBC),
                    new ExecuteAsSettingDto(true, "{{userId}}", false)))
                    .as(type.name()).isInstanceOf(BusinessException.class);
        }
        assertThat(storedOn()).isFalse();
    }

    @Test
    @DisplayName("서식에 주체 자리가 없으면 켤 수 없다 — 모든 주체가 같은 롤로 접힌다")
    void templateWithoutSubjectSlotIsRejected() {
        assertThatThrownBy(() -> service.save(conn(DbType.MSSQL, ConnectionType.JDBC),
                new ExecuteAsSettingDto(true, "app_reader", false)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("{{userId}}");
    }

    @Test
    @DisplayName("켜진 연결에서 빈 주체·없는 사람·허용 문자 밖 이름은 실행 거부다")
    void enabledConnectionRefusesUnresolvableSubjects() {
        DbSource pg = conn(DbType.POSTGRESQL, ConnectionType.JDBC);
        service.save(pg, new ExecuteAsSettingDto(true, "{{userId}}", false));

        assertThatThrownBy(() -> service.roleNameFor(pg, " "))
                .isInstanceOf(BusinessException.class).hasMessageContaining("비어");

        when(users.findLive("ghost")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.roleNameFor(pg, "ghost"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("유효하지 않아");

        assertThatThrownBy(() -> service.roleNameFor(pg, "a\"; DROP ROLE x; --"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("허용 문자");
    }

    @Test
    @DisplayName("읽을 수 없는 설정은 꺼짐으로 접히지 않는다 — 그 연결의 실행은 거부된다")
    void unreadableSettingIsNotOff() {
        unreadable();
        assertThatThrownBy(() -> service.current(3L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("읽을 수 없어");
    }
}
