package com.daquv.quvi.service.notification;

import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 알림 조건의 DB Source 선택지는 각 DB Source 의 활성 여부를 싣는다. 새 조건을 걸 칸이 비활성 DB Source 를
 * 거를 수 있어야 하고, 이미 비활성 DB Source 를 가리키는 조건의 이름은 계속 그려져야 해서 비활성인 것도 목록에서 빠지지 않는다.
 *
 * Rule: DB-A5
 */
class NotificationConditionSourceActiveTest {

    private static final Long UNIVERSE = 7L;

    @Test
    void theSourceChoicesKeepInactiveDbSourcesAndSayWhichAreActive() {
        DbSourceService db = mock(DbSourceService.class);
        when(db.labelsByConnectionId()).thenReturn(Map.of(11L, "sales", 12L, "legacy"));
        when(db.bindingIdForTurn(anyString(), any())).thenReturn(1L);
        when(db.findById(11L)).thenReturn(Optional.of(DbSource.builder().id(11L).status("ACTIVE").build()));
        when(db.findById(12L)).thenReturn(Optional.of(DbSource.builder().id(12L).status("INACTIVE").build()));
        UniverseSourceRepository bindings = mock(UniverseSourceRepository.class);
        when(bindings.findByUniverseIdAndSourceKindOrderByUniverseSourceIdAsc(UNIVERSE, UniverseSourceKind.DB))
                .thenReturn(List.of(binding(1L, 11L), binding(2L, 12L), binding(3L, 13L)));

        List<NotificationSettingsView.SourceOption> sources = service(db, bindings).view("alice").sources();

        assertThat(sources).extracting(NotificationSettingsView.SourceOption::universeSourceId)
                .containsExactly(1L, 2L, 3L);
        // 지워진 DbSource 를 가리키는 자리도 고를 수 없다.
        assertThat(sources).extracting(NotificationSettingsView.SourceOption::active)
                .containsExactly(true, false, false);
    }

    private static UniverseSource binding(Long id, Long connectionId) {
        UniverseSource b = UniverseSource.builder()
                .universeId(UNIVERSE).sourceKind(UniverseSourceKind.DB).sourceId(connectionId).build();
        ReflectionTestUtils.setField(b, "universeSourceId", id);
        return b;
    }

    private static NotificationSettingsService service(DbSourceService db, UniverseSourceRepository bindings) {
        TextStoreService textStore = mock(TextStoreService.class);
        NamedLock lock = new NamedLock(mock(SchedulerLockRepository.class), mock(LeaseService.class),
                mock(PlatformTransactionManager.class)) {
            @Override
            public <T> T inLock(String lockName, Supplier<T> work) {
                return work.get();
            }
        };
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE);
        McpServerVersionService mcp = mock(McpServerVersionService.class);
        when(mcp.catalog()).thenReturn(new McpServerVersionService.Catalog(false, List.of()));
        NotificationMailSettings mailSettings = mock(NotificationMailSettings.class);
        when(mailSettings.current()).thenReturn(new NotificationMailRelay(true, "localhost", 25, "", "", false,
                "q@example.com"));
        return new NotificationSettingsService(settings, new NotificationSettingsStore(textStore, lock, "", 50, 1440, 0),
                InMemoryNotificationLedger.create(textStore, lock), mock(NotificationConditionRunner.class),
                new NotificationSender(List.of()), mailSettings, mcp, db, bindings, mock(NotificationMailStyleStore.class));
    }
}
