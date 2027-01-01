package com.daquv.quvi.service.guardrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — prompt injection has no text detector: a policy saved with the retired text injection rule still
 * reads, without that rule, and a Resources Version entry holding one is not restored.
 *

 */
class RetiredTextInjectionRuleDoesNotRunTest {

    private static final String STORED = """
            {"mode":"ENFORCE","rules":{
              "inbound-injection":{"direction":"INBOUND","detector":"INJECTION","action":"BLOCK","enabled":true},
              "inbound-pii":{"direction":"INBOUND","detector":"PII","action":"FLAG","enabled":true}}}""";

    private GuardrailPolicyService policyStoring(String json) {
        TextStoreService store = mock(TextStoreService.class);
        when(store.read(eq(TextStoreEntityType.GUARDRAIL), any(), any())).thenReturn(json);
        return new GuardrailPolicyService(store, new ObjectMapper(), mock(CheckpointVersionService.class),
                mock(NamedLock.class));
    }

    @Test
    void aStoredTextInjectionRuleIsDroppedAndTheRestOfThePolicyStands() {
        GuardrailPolicyService.Document doc = policyStoring(STORED).current(null);

        assertThat(doc.mode()).isEqualTo(GuardrailPolicyService.Mode.ENFORCE);
        assertThat(doc.rules()).containsOnlyKeys("inbound-pii");
    }

    @Test
    void aVersionEntryHoldingATextInjectionRuleIsNotRestored() {
        GuardrailPolicyService policy = policyStoring(null);
        Map<String, Object> state = Map.of("direction", "INBOUND", "detector", "INJECTION", "action", "BLOCK",
                "enabled", true, "tools", List.of(), "fields", List.of(), "patterns", List.of(), "kinds", List.of());

        assertThatThrownBy(() -> policy.restoreRule(null, "inbound-injection", state))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Prefill Judge");
    }
}
