package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;

/**
 * Purpose: invariant — a Guardrail rule the agent adds or changes gets the limit the screen would: a limit nobody gave
 * that is empty or the old detector's default becomes the new detector's default when the detector changes, a new rule
 * without a limit takes its detector's default, and a limit a person set stays. The card shows the limit it will save.
 *
 * Rule: GR-I9
 */
class McpGuardrailRuleLimitFollowsDetectorTest {

    private static final SettingScope SCOPE = new SettingScope("user1", 1L, 7L);

    private final GuardrailPolicyService policy = mock(GuardrailPolicyService.class);
    private final GuardrailService guardrails = mock(GuardrailService.class);
    private final GuardrailScope guardrailScope = mock(GuardrailScope.class);
    private final McpGuardrailSettingArea area = new McpGuardrailSettingArea(policy, guardrails, guardrailScope);

    @BeforeEach
    void setUp() {
        GuardrailScope.Viewer viewer = new GuardrailScope.Viewer(false, 1L);
        when(guardrailScope.viewer()).thenReturn(viewer);
        when(guardrailScope.writable(GuardrailScope.UNIVERSE)).thenReturn(1L);
        when(guardrails.overview(viewer)).thenReturn(new GuardrailService.Overview(
                new GuardrailService.LayerView(null, null, GuardrailPolicyService.Mode.ENFORCE, List.of(), false),
                new GuardrailService.LayerView(1L, "Acme", GuardrailPolicyService.Mode.ENFORCE, List.of(), true),
                List.of(), 7));
        Map<String, GuardrailRule> rules = new HashMap<>();
        rules.put("rate", rule(GuardrailRule.Detector.RATE, 60, 60));
        rules.put("rate-set", rule(GuardrailRule.Detector.RATE, 30, 60));
        rules.put("size", rule(GuardrailRule.Detector.SIZE, 4000, null));
        when(policy.read(1L)).thenReturn(new GuardrailPolicyService.Document(GuardrailPolicyService.Mode.ENFORCE,
                rules));
    }

    @Test
    void aRateDefaultLimitBecomesTheSizeDefaultWhenTheDetectorChanges() {
        SettingEdit edit = update("rate", Map.of("detector", "SIZE"));

        assertThat(area.plan(SCOPE, edit).changes()).extracting(ConfirmRequiredData.Change::target, ConfirmRequiredData.Change::from,
                        ConfirmRequiredData.Change::to)
                .contains(tuple("limit", "60", "4000"));
        assertThat(saved(edit).limit()).isEqualTo(4000);
    }

    @Test
    void aSizeDefaultLimitBecomesTheRateDefaultWhenTheDetectorChanges() {
        SettingEdit edit = update("size", Map.of("detector", "RATE"));

        assertThat(area.plan(SCOPE, edit).changes()).extracting(ConfirmRequiredData.Change::target, ConfirmRequiredData.Change::from,
                        ConfirmRequiredData.Change::to)
                .contains(tuple("limit", "4000", "60"));
        assertThat(saved(edit).limit()).isEqualTo(60);
    }

    @Test
    void aLimitAPersonSetStaysWhenTheDetectorChanges() {
        SettingEdit edit = update("rate-set", Map.of("detector", "SIZE"));

        assertThat(area.plan(SCOPE, edit).changes()).extracting(ConfirmRequiredData.Change::target)
                .doesNotContain("limit");
        assertThat(saved(edit).limit()).isEqualTo(30);
    }

    @Test
    void aLimitGivenWithTheDetectorChangeIsTheOneSaved() {
        SettingEdit edit = update("rate", Map.of("detector", "SIZE", "limit", 500));

        assertThat(saved(edit).limit()).isEqualTo(500);
    }

    @Test
    void aNewRuleWithoutALimitTakesItsDetectorsDefault() {
        SettingEdit edit = new SettingEdit(SettingEdit.ADD, null, Map.of("layer", GuardrailScope.UNIVERSE,
                "ruleId", "inbound-size", "direction", "INBOUND", "detector", "SIZE", "action", "BLOCK"));

        assertThat(area.plan(SCOPE, edit).changes()).extracting(ConfirmRequiredData.Change::target, ConfirmRequiredData.Change::from,
                        ConfirmRequiredData.Change::to)
                .contains(tuple("limit", null, "4000"));
        area.apply(SCOPE, edit, Map.of());
        ArgumentCaptor<GuardrailRule> rule = ArgumentCaptor.forClass(GuardrailRule.class);
        verify(policy).put(eq(1L), eq("inbound-size"), rule.capture());
        assertThat(rule.getValue().limit()).isEqualTo(4000);
    }

    private static SettingEdit update(String ruleId, Map<String, Object> values) {
        return new SettingEdit(SettingEdit.UPDATE, GuardrailScope.UNIVERSE + ":" + ruleId, values);
    }

    private GuardrailRule saved(SettingEdit edit) {
        area.apply(SCOPE, edit, Map.of());
        ArgumentCaptor<GuardrailRule> rule = ArgumentCaptor.forClass(GuardrailRule.class);
        verify(policy).put(eq(1L), any(), rule.capture());
        return rule.getValue();
    }

    private static GuardrailRule rule(GuardrailRule.Detector detector, Integer limit, Integer windowSeconds) {
        return new GuardrailRule(GuardrailRule.Direction.INBOUND, detector, GuardrailRule.Action.BLOCK, true,
                List.of(), List.of(), limit, windowSeconds, List.of(), null, List.of());
    }
}
