package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventConditionRequest;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — DB Source 를 고르지 않은 event 조건은 Universe 의 기본 자리(첫 DB Source)를 기록하지 않는다. Universe 가 DB
 * Source 를 하나만 들지 않았으면 등록·수정 요청이 거절되고, 이미 빈 자리로 저장된 조건은 첫 소스에서 돌지 않고 거절된다. DB Source 가
 * 하나면 그것이 기록된다.
 *
 * Rule: MEV-I5, UNI-I3
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class McpEventConditionUndesignatedSourceTest {

    @Mock private SettingService settings;
    @Mock private UniverseService universes;
    @Mock private UserRoleService roles;

    @InjectMocks private DbSourceService connections;

    private final MemoryStore store = new MemoryStore();
    private McpEventEvaluator evaluator;
    private McpEventConditionService service;

    @BeforeEach
    void setUp() {
        when(settings.universeIdOf(anyString())).thenReturn(7L);
        when(roles.authenticationOf(anyString())).thenAnswer(inv -> Optional.of(new UsernamePasswordAuthenticationToken(
                inv.getArgument(0), null, List.of(new SimpleGrantedAuthority("ROLE_SIGNED_IN")))));
        evaluator = new McpEventEvaluator(connections, null, roles);
        service = new McpEventConditionService(store, settings, connections, mock(UniverseSourceViewService.class),
                evaluator, new PhysicalSqlGateway(new SqlServiceFactory(), null), null, null, List.of(), true, false);
    }

    @Test
    void withSeveralDbSourcesTheRequestIsRefusedAndNothingIsStored() {
        severalDbSources();

        assertThatThrownBy(() -> service.requestRegister(request(), "kim"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("choose the DB Source");
        assertThat(store.entries(7L)).isEmpty();
    }

    @Test
    void withSeveralDbSourcesAnEditNamingNoDbSourceIsRefused() {
        when(universes.findSoleDbBindingIdForUniverse(7L)).thenReturn(31L);
        service.requestRegister(request(), "kim");
        String id = store.entries(7L).get(0).getId();
        severalDbSources();

        assertThatThrownBy(() -> service.requestUpdate(id, request(), "kim"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("choose the DB Source");
        assertThat(store.entries(7L).get(0).getRevisions()).hasSize(1);
    }

    @Test
    void aConditionStoredWithAnEmptyCoordinateIsRefusedRatherThanRunOnTheFirstDbSource() {
        severalDbSources();

        assertThatThrownBy(() -> evaluator.run("kim", null, "SELECT 1 FROM t", null, "mcp-event-x"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("designate the DB Source");
        assertThatThrownBy(() -> service.test(request(), "kim")).isInstanceOf(BusinessException.class);
    }

    @Test
    void withOneDbSourceThatSourceIsRecorded() {
        when(universes.findSoleDbBindingIdForUniverse(7L)).thenReturn(31L);

        service.requestRegister(request(), "kim");

        assertThat(storedDefinition().getUniverseSourceId()).isEqualTo(31L);
    }

    private void severalDbSources() {
        DbSource first = DbSource.builder().id(21L).status("ACTIVE").build();
        when(universes.findSoleDbBindingIdForUniverse(7L)).thenReturn(null);
        when(universes.findSoleDbConnectionForUniverse(7L)).thenReturn(Optional.empty());
        when(universes.defaultDbConnectionForUniverse(7L)).thenReturn(Optional.of(first));
        when(universes.universeSourceIdFor(7L, 21L)).thenReturn(11L);
    }

    private McpEventCondition storedDefinition() {
        return store.entries(7L).get(0).getRevisions().get(0).getDefinition();
    }

    private static McpEventConditionRequest request() {
        return new McpEventConditionRequest("sales.drop", "Sales dropped", "SELECT 1 FROM t", List.of(), 10, null,
                "BECOMES_MET", null, "COUNT", false, null, null, null);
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
