package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventConditionRequest;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — event 조건의 정의(SQL 포함)는 요청으로만 바뀌고, 요청자가 아닌 운영자가 승인해야 쓰인다. 승인 전의 등록은
 * {@code events/list} 와 확인에 없고 켤 수도 없다. 조건 하나에 대기 요청은 하나다. 수정 요청이 기다리는 동안은 승인된 정의가 그대로
 * 쓰인다. 켬/끔은 승인 밖이다.
 *
 * Rule: MEV-I4
 */
class McpEventApprovalTest {

    private final MemoryStore store = new MemoryStore();
    private McpEventConditionService service;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(7L);
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.savedCoordinateForTurn(anyString(), any())).thenReturn(11L);
        service = new McpEventConditionService(store, settings, connections, mock(UniverseSourceViewService.class), null,
                new PhysicalSqlGateway(new SqlServiceFactory(), null), null, null, List.of(), true, false);
    }

    @Test
    void aRegistrationIsLiveOnlyAfterSomeoneElseApprovesIt() {
        String id = service.requestRegister(request("SELECT 1 FROM t", true), "kim").path("id").asText();
        assertThat(store.conditions(7L)).isEmpty();
        assertThatThrownBy(() -> service.setEnabled(id, true, "kim")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.approve(id, 1, "kim")).isInstanceOf(BusinessException.class);

        service.approve(id, 1, "lee");
        List<McpEventCondition> live = store.conditions(7L);
        assertThat(live).hasSize(1);
        assertThat(live.get(0).getSql()).isEqualTo("SELECT 1 FROM t");
        assertThat(live.get(0).getUniverseSourceId()).isEqualTo(11L);
        assertThat(live.get(0).isEnabled()).isTrue();
    }

    @Test
    void anEditWaitsWhileTheApprovedDefinitionKeepsRunning() {
        String id = service.requestRegister(request("SELECT 1 FROM t", true), "kim").path("id").asText();
        service.approve(id, 1, "lee");

        service.requestUpdate(id, request("SELECT 2 FROM t", true), "kim");
        assertThat(store.conditions(7L).get(0).getSql()).isEqualTo("SELECT 1 FROM t");
        assertThatThrownBy(() -> service.requestUpdate(id, request("SELECT 3 FROM t", true), "park"))
                .isInstanceOf(BusinessException.class);

        service.reject(id, 2, null, "kim"); // 요청자는 거둘 수 있다
        assertThat(store.conditions(7L).get(0).getSql()).isEqualTo("SELECT 1 FROM t");

        service.requestUpdate(id, request("SELECT 3 FROM t", true), "park");
        service.approve(id, 3, "kim");
        assertThat(store.conditions(7L).get(0).getSql()).isEqualTo("SELECT 3 FROM t");
        assertThat(store.entries(7L).get(0).getRevisions()).extracting(McpEventEntry.Revision::getStatus)
                .containsExactly(McpEventEntry.Status.SUPERSEDED, McpEventEntry.Status.REJECTED, McpEventEntry.Status.ACTIVE);
    }

    @Test
    void turningOnAndOffIsOutsideApproval() {
        String id = service.requestRegister(request("SELECT 1 FROM t", false), "kim").path("id").asText();
        service.approve(id, 1, "lee");
        assertThat(store.conditions(7L).get(0).isEnabled()).isFalse();
        service.setEnabled(id, true, "kim");
        assertThat(store.conditions(7L).get(0).isEnabled()).isTrue();
    }

    private static McpEventConditionRequest request(String sql, boolean enabled) {
        return new McpEventConditionRequest("sales.drop", "Sales dropped", sql, List.of(), 10, null, "BECOMES_MET",
                null, "COUNT", enabled, null, null, null);
    }

    /** 조건 문서 하나를 메모리에 둔 저장소. */
    private static final class MemoryStore extends McpEventStore {
        private List<McpEventEntry> entries = new ArrayList<>();

        MemoryStore() {
            super(null, null, null, null);
        }

        @Override
        public List<McpEventEntry> entries(Long universeId) {
            return entries;
        }

        @Override
        public List<McpEventEntry> changeEntries(Long universeId, Consumer<List<McpEventEntry>> change) {
            List<McpEventEntry> copy = new ArrayList<>(entries);
            change.accept(copy);
            entries = copy;
            return copy;
        }

        @Override
        public List<McpEventSubscription> subscriptions(Long universeId) {
            return List.of();
        }
    }
}
