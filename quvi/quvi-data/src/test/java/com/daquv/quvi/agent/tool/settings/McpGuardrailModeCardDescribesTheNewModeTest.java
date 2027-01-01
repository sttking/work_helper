package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;

/**
 * Purpose: invariant — the confirmation card for a Guardrail layer's mode change describes what Block and Mask rules
 * do in the mode being set, not in the mode the layer leaves; a rule change on a layer in Monitor still says its Block
 * and Mask rules only leave an Event.
 */
class McpGuardrailModeCardDescribesTheNewModeTest {

    private static final SettingScope SCOPE = new SettingScope("user1", 1L, 7L);

    private final GuardrailPolicyService policy = mock(GuardrailPolicyService.class);
    private final GuardrailScope guardrailScope = mock(GuardrailScope.class);
    private final McpGuardrailSettingArea area = new McpGuardrailSettingArea(policy, mock(GuardrailService.class),
            guardrailScope);

    @Test
    void switchingToEnforceSaysBlockAndMaskStartActing() {
        layerIn(GuardrailPolicyService.Mode.MONITOR);

        String effect = area.plan(SCOPE, setMode("ENFORCE")).effect().english();

        assertThat(effect).contains("a Block rule refuses").doesNotContain("only leave");
    }

    @Test
    void switchingToMonitorSaysBlockAndMaskStopActing() {
        layerIn(GuardrailPolicyService.Mode.ENFORCE);

        String effect = area.plan(SCOPE, setMode("MONITOR")).effect().english();

        assertThat(effect).contains("no longer refuse or mask").contains("only leave an Event");
    }

    @Test
    void aRuleChangeOnAMonitorLayerSaysBlockAndMaskOnlyLeaveAnEvent() {
        layerIn(GuardrailPolicyService.Mode.MONITOR);
        SettingEdit add = new SettingEdit(SettingEdit.ADD, null, Map.of("layer", GuardrailScope.UNIVERSE,
                "ruleId", "inbound-size", "direction", "INBOUND", "detector", "SIZE", "action", "BLOCK"));

        assertThat(area.plan(SCOPE, add).effect().english()).contains("only leaves an Event");
    }

    private void layerIn(GuardrailPolicyService.Mode mode) {
        when(guardrailScope.writable(GuardrailScope.UNIVERSE)).thenReturn(1L);
        when(policy.read(1L)).thenReturn(new GuardrailPolicyService.Document(mode, Map.of()));
    }

    private static SettingEdit setMode(String mode) {
        return new SettingEdit(SettingEdit.SET, null, Map.of("layer", GuardrailScope.UNIVERSE, "mode", mode));
    }
}
