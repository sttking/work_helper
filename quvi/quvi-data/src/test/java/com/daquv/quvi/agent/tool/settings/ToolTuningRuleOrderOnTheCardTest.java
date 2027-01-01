package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.service.tooltuning.ResponseRule;
import com.daquv.quvi.service.tooltuning.ToolTuning;
import com.daquv.quvi.service.tooltuning.ToolTuningService;

/**
 * Purpose: invariant — Tool Tuning response rules apply in list order, so a set that only reorders them is a change:
 * the card shows the old and new order instead of answering that nothing changes, while removing a rule or adding one
 * at the end shows no order line.
 */
class ToolTuningRuleOrderOnTheCardTest {

    private static final SettingScope SCOPE = new SettingScope("user1", 1L, 7L);
    private static final Map<String, Object> FIRST = rule("first", "REPLACE", "Use the catalog.");
    private static final Map<String, Object> SECOND = rule("second", "REPLACE", "Ask the operator.");
    private static final Map<String, Object> THIRD = rule("third", "APPEND", "See the guide.");

    private final ToolTuningService service = mock(ToolTuningService.class);
    private final ToolTuningSettingArea area = new ToolTuningSettingArea(service);

    @BeforeEach
    void setUp() {
        when(service.current(7L)).thenReturn(new ToolTuning(Map.of(), List.of(stored(FIRST), stored(SECOND))));
    }

    @Test
    void aReorderOnlySetShowsTheNewOrder() {
        List<ConfirmRequiredData.Change> changes = plan(SECOND, FIRST);

        assertThat(changes).extracting(ConfirmRequiredData.Change::target, ConfirmRequiredData.Change::from,
                        ConfirmRequiredData.Change::to)
                .containsExactly(tuple("response rule order", "first, second", "second, first"));
    }

    @Test
    void aNewRuleAheadOfTheOthersShowsTheNewOrder() {
        List<ConfirmRequiredData.Change> changes = plan(THIRD, FIRST, SECOND);

        assertThat(changes).extracting(ConfirmRequiredData.Change::target)
                .containsExactly("response rule third", "response rule order");
    }

    @Test
    void removingARuleOrAddingOneAtTheEndShowsNoOrderLine() {
        assertThat(plan(SECOND)).extracting(ConfirmRequiredData.Change::target)
                .containsExactly("response rule first");
        assertThat(plan(FIRST, SECOND, THIRD)).extracting(ConfirmRequiredData.Change::target)
                .containsExactly("response rule third");
    }

    @Test
    void theSameRulesInTheSameOrderAreNoChange() {
        assertThat(plan(FIRST, SECOND)).isEmpty();
    }

    @SafeVarargs
    private List<ConfirmRequiredData.Change> plan(Map<String, Object>... rules) {
        return area.plan(SCOPE, new SettingEdit(SettingEdit.SET, null, Map.of("responses", List.of(rules)))).changes();
    }

    private static Map<String, Object> rule(String id, String mode, String text) {
        return Map.of("id", id, "tool", "ExecuteSql", "code", "INVALID_ARGUMENT", "mode", mode, "text", text);
    }

    private static ResponseRule stored(Map<String, Object> r) {
        return new ResponseRule((String) r.get("id"), (String) r.get("tool"), (String) r.get("code"), null,
                ResponseRule.Mode.valueOf((String) r.get("mode")), (String) r.get("text"));
    }
}
