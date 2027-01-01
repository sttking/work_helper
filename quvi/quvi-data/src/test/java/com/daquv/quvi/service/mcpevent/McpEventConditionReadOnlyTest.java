package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventConditionRequest;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — event 조건의 SQL 이 읽기 전용 SELECT 하나가 아니면 등록·수정 요청에서 거절되고 아무것도 저장되지 않는다.
 * {@code WITH} 로 열어도 끝이 쓰기 문장이면, {@code SELECT … INTO} 면 승인까지 가지 않는다. 자리({@code :name})가 있는 읽기 SQL 은
 * 받는다.
 *
 * Rule: MEV-I5
 */
class McpEventConditionReadOnlyTest {

    private final MemoryStore store = new MemoryStore();
    private McpEventConditionService service;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(7L);
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.savedCoordinateForTurn(anyString(), any())).thenReturn(11L);
        when(connections.dbSourceForTurn(anyString(), eq(11L))).thenReturn(Optional.of(
                DbSource.builder().id(21L).dbType(DbType.POSTGRESQL).status(DbSource.STATUS_ACTIVE).build()));
        service = new McpEventConditionService(store, settings, connections, mock(UniverseSourceViewService.class), null,
                new PhysicalSqlGateway(new SqlServiceFactory(), null), null, null, List.of(), true, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "WITH gone AS (SELECT id FROM orders) DELETE FROM orders WHERE id IN (SELECT id FROM gone)",
            "WITH x AS (SELECT 1 AS id) INSERT INTO orders (id) SELECT id FROM x",
            "SELECT id INTO copied FROM orders"})
    void aConditionThatWritesIsRefusedWhenRequested(String sql) {
        assertThatThrownBy(() -> service.requestRegister(request(sql, List.of()), "kim"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("read-only SELECT");
        assertThat(store.entries(7L)).isEmpty();
    }

    @Test
    void anEditThatWritesIsRefusedAndTheApprovedDefinitionStays() {
        String id = service.requestRegister(request("SELECT 1 FROM orders", List.of()), "kim").path("id").asText();
        service.approve(id, 1, "lee");

        assertThatThrownBy(() -> service.requestUpdate(id,
                request("WITH x AS (SELECT 1) UPDATE orders SET status = 'X'", List.of()), "kim"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("read-only SELECT");
        assertThat(store.entries(7L).get(0).getRevisions()).hasSize(1);
    }

    @Test
    void aReadingConditionWithSlotsIsAccepted() {
        List<McpEventCondition.Parameter> params = List.of(
                new McpEventCondition.Parameter("since", McpEventCondition.ParameterType.DATE, null, null),
                new McpEventCondition.Parameter("floor", McpEventCondition.ParameterType.NUMBER, null, null),
                new McpEventCondition.Parameter("region", McpEventCondition.ParameterType.TEXT, null, null));

        service.requestRegister(request("WITH recent AS (SELECT id, amount FROM orders WHERE created_at >= :since"
                + " AND region = :region) SELECT id FROM recent WHERE amount < :floor", params), "kim");

        assertThat(store.entries(7L)).hasSize(1);
    }

    private static McpEventConditionRequest request(String sql, List<McpEventCondition.Parameter> parameters) {
        return new McpEventConditionRequest("sales.drop", "Sales dropped", sql, parameters, 10, null, "BECOMES_MET",
                null, "COUNT", false, null, null, null);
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
