package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;

/**
 * Purpose: invariant — the Guardrail test the agent runs (EditResources op test, area mcpGuardrail) tries the sentence on the
 * layers the person in the conversation would meet, writes no policy, and takes only the screen's four inputs; a missing or
 * unknown input is refused with the valid values instead of being run as an empty sentence.
 *
 * Rule: GR-I7
 */
class McpGuardrailSentenceTestTest {

    private static final SettingScope SCOPE = new SettingScope("user1", 1L, 7L);

    private final GuardrailPolicyService policy = mock(GuardrailPolicyService.class);
    private final GuardrailService guardrails = mock(GuardrailService.class);
    private final GuardrailScope guardrailScope = mock(GuardrailScope.class);
    private final McpGuardrailSettingArea area = new McpGuardrailSettingArea(policy, guardrails, guardrailScope);
    private final GuardrailScope.Viewer viewer = new GuardrailScope.Viewer(false, 1L);
    private final GuardrailService.TestResult result = new GuardrailService.TestResult("PASS", "PASS", "hello",
            List.of());

    @BeforeEach
    void setUp() {
        when(guardrailScope.viewer()).thenReturn(viewer);
        when(guardrails.test(any(), any())).thenReturn(result);
    }

    @Test
    void theSentenceIsTriedForThePersonsViewerAndNothingIsWritten() {
        Map<String, Object> values = new HashMap<>();
        values.put("direction", "inbound");
        values.put("tool", " ");
        values.put("field", "query");
        values.put("testSentence", "call 010-1234-5678");

        Object out = area.test(SCOPE, "sentence", null, values);

        assertThat(out).isSameAs(result);
        ArgumentCaptor<GuardrailService.TestRequest> sent = ArgumentCaptor.forClass(GuardrailService.TestRequest.class);
        verify(guardrails).test(eq(viewer), sent.capture());
        assertThat(sent.getValue()).isEqualTo(new GuardrailService.TestRequest(GuardrailRule.Direction.INBOUND, null,
                "query", "call 010-1234-5678"));
        verifyNoInteractions(policy);
    }

    @Test
    void theTestIsListedForTheArea() {
        assertThat(area.tests()).containsKey("sentence");
    }

    @Test
    void aMissingOrUnknownInputIsRefusedAndNothingIsRun() {
        assertRefused(Map.of("testSentence", "x"), "direction is required");
        assertRefused(Map.of("direction", "SIDEWAYS", "testSentence", "x"), "INBOUND, OUTBOUND");
        assertRefused(Map.of("direction", "INBOUND", "testSentence", "  "), "testSentence is required");
        assertRefused(Map.of("direction", "INBOUND"), "testSentence is required");
        assertRefused(Map.of("direction", "INBOUND", "testSentence", "x", "text", "y"), "[text] do not apply");
        assertRefused(Map.of("direction", "INBOUND", "testSentence",
                "x".repeat(GuardrailService.MAX_TEST_TEXT + 1)), "at most " + GuardrailService.MAX_TEST_TEXT);
        assertThatThrownBy(() -> area.test(SCOPE, "sentence", "5", Map.of("direction", "INBOUND", "testSentence", "x")))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("not id");
        assertThatThrownBy(() -> area.test(SCOPE, "other", null, Map.of())).isInstanceOf(SettingRefusal.class)
                .hasMessageContaining("sentence");
        verifyNoInteractions(guardrails);
    }

    private void assertRefused(Map<String, Object> values, String reason) {
        assertThatThrownBy(() -> area.test(SCOPE, "sentence", null, values)).isInstanceOf(SettingRefusal.class)
                .hasMessageContaining(reason);
    }
}
