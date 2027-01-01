package com.daquv.quvi.service.suggestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SemanticLayerService;

/**
 * Purpose: invariant — <b>누가 남기든, 새 Expression·Join 을 더하자는 Suggestion 은 그 식이 main 에서 저장 검사에 걸리면 남지
 * 않고, 거절 문구에 저장 검사의 까닭을 실어 남긴 쪽이 고쳐 다시 낼 수 있게 한다.</b> 이름이 main 에 이미 있으면 그 거절이 먼저다.
 * 고치기·지우기와 Context 는 이 검사를 받지 않는다.
 *
 * Rule: SG-I20
 */
class NoSuggestionTheSaveWouldRefuseTest {

    private static final long MAIN = 3L;

    private final List<Suggestion> queue = new ArrayList<>();
    private final NewItemIdentity newItemIdentity = mock(NewItemIdentity.class);
    private final SemanticLayerService sl = mock(SemanticLayerService.class);
    private AgentSuggestionService service;

    @BeforeEach
    void setUp() {
        SuggestionStore store = mock(SuggestionStore.class);
        when(store.appendUnless(any(Suggestion.class), any())).thenAnswer(inv -> {
            Suggestion s = inv.getArgument(0);
            Consumer<List<Suggestion>> refuse = inv.getArgument(1);
            refuse.accept(List.copyOf(queue));
            queue.add(s);
            return s;
        });
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(7L);
        when(newItemIdentity.mainOf(7L)).thenReturn(MAIN);
        service = new AgentSuggestionService(store, settings, mock(WorkflowRepository.class), newItemIdentity, sl);
    }

    private Suggestion prospector(String tool, Map<String, Object> args) {
        return service.suggestEdit(new AgentSuggestionService.SuggestionTurn(Source.PROSPECTOR, 7L, "wf-p", "user1",
                List.of()), tool, args, "사용자가 정의했다", null);
    }

    @Test
    void anExpressionNamingAColumnTheSemanticLayerLacksIsRefusedWithTheSaveCheckReason() {
        when(sl.refusalOfNewExpression(eq(MAIN), eq("weekend_only"), anyString(), eq(true)))
                .thenReturn("Expression expr 카탈로그 검증 실패: orders.day_name");

        assertThatThrownBy(() -> prospector("AddExpression",
                Map.of("name", "weekend_only", "expr", "orders.day_name IN ('SAT', 'SUN')", "referenceable", true)))
                .isInstanceOf(AgentSuggestionService.Refused.class)
                .hasMessageContaining("orders.day_name")
                .hasMessageContaining("GetTableSchema");
        assertThat(queue).isEmpty();
    }

    @Test
    void anExpressionThatPassesTheSaveCheckIsLeft() {
        when(sl.refusalOfNewExpression(anyLong(), anyString(), anyString(), anyBoolean())).thenReturn(null);

        prospector("AddExpression", Map.of("name", "weekend_only", "expr", "orders.day_no IN (6, 7)"));

        assertThat(queue).hasSize(1);
    }

    @Test
    void aJoinTheSaveWouldRefuseIsRefusedForAnySource() {
        when(sl.refusalOfNewJoin(eq(MAIN), eq("orders_regions"), anyString())).thenReturn("Join expr 파싱 실패");

        assertThatThrownBy(() -> service.suggestEdit("wf-1", "user1", "지역별 주문", List.of(), "AddJoin",
                Map.of("name", "orders_regions", "expr", "JOIN regions ON"), "r", null))
                .isInstanceOf(AgentSuggestionService.Refused.class)
                .hasMessageContaining("파싱 실패");
        assertThat(queue).isEmpty();
    }

    @Test
    void aNameAlreadyOnMainKeepsItsOwnRefusal() {
        when(newItemIdentity.takenOnMain(eq(7L), anyString(), any())).thenReturn("'weekend_only' is already on main.");
        when(sl.refusalOfNewExpression(anyLong(), anyString(), anyString(), anyBoolean())).thenReturn("anything");

        assertThatThrownBy(() -> prospector("AddExpression", Map.of("name", "weekend_only", "expr", "x")))
                .hasMessageContaining("already on main")
                .hasMessageContaining("Suggest an edit");
    }

    @Test
    void changesAndContextAreNotSaveChecked() {
        when(sl.refusalOfNewExpression(anyLong(), anyString(), any(), anyBoolean())).thenReturn("would fail");

        prospector("EditExpression", Map.of("name", "weekend_only", "expr", "anything"));
        prospector("AddContext", Map.of("type", "memory", "name", "n", "content", "c"));

        assertThat(queue).hasSize(2);
    }
}
