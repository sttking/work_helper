package com.daquv.quvi.service.guardrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.settings.McpGuardrailSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingRefusal;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 한 층의 규칙은 {@link GuardrailPolicyService#MAX_RULES} 개를 넘지 않는다. 시작 규칙 더하기도 규칙 하나 더하기처럼
 * 넘칠 때는 거절하고 아무것도 쓰지 않는다 — 화면의 저장도, agent 확인 카드의 계획도. 시작 규칙이 이미 다 있으면 넘친 층이라도 막지 않는다.
 */
class GuardrailStarterRulesKeepTheRuleCapTest {

    private static final Long UNIVERSE = 1L;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<String> stored = new AtomicReference<>();
    private final GuardrailScope guardrailScope = mock(GuardrailScope.class);
    private GuardrailPolicyService policy;
    private McpGuardrailSettingArea area;

    @BeforeEach
    void setUp() {
        TextStoreService store = mock(TextStoreService.class);
        when(store.read(eq(TextStoreEntityType.GUARDRAIL), any(), any())).thenAnswer(inv -> stored.get());
        doAnswer(inv -> {
            stored.set(inv.getArgument(3));
            return null;
        }).when(store).write(eq(TextStoreEntityType.GUARDRAIL), any(), any(), any());
        policy = new GuardrailPolicyService(store, objectMapper, mock(CheckpointVersionService.class),
                mock(NamedLock.class));
        when(guardrailScope.writable(GuardrailScope.UNIVERSE)).thenReturn(UNIVERSE);
        area = new McpGuardrailSettingArea(policy, mock(GuardrailService.class), guardrailScope);
    }

    @Test
    void theStarterSetThatWouldPushALayerPastTheCapIsRefusedAndNothingIsWritten() throws Exception {
        int room = GuardrailPolicyService.starterRules().size() - 1;
        seed(GuardrailPolicyService.MAX_RULES - room);
        String before = stored.get();

        assertThatThrownBy(() -> policy.addStarterRules(UNIVERSE)).isInstanceOf(BusinessException.class);
        assertThat(stored.get()).isEqualTo(before);

        assertThatThrownBy(() -> area.plan(scope(), starterEdit()))
                .isInstanceOfSatisfying(SettingRefusal.class,
                        r -> assertThat(r.code()).isEqualTo(ToolResponse.INVALID_ARGUMENT));
    }

    @Test
    void theStarterSetThatFillsTheLayerExactlyIsAdded() throws Exception {
        seed(GuardrailPolicyService.MAX_RULES - GuardrailPolicyService.starterRules().size());

        assertThat(area.plan(scope(), starterEdit()).changes())
                .hasSize(GuardrailPolicyService.starterRules().size());
        assertThat(policy.addStarterRules(UNIVERSE).rules()).hasSize(GuardrailPolicyService.MAX_RULES);
    }

    @Test
    void aFullLayerThatAlreadyHasTheStarterSetIsNotRefusedForTheCap() throws Exception {
        Map<String, GuardrailRule> rules = new LinkedHashMap<>(GuardrailPolicyService.starterRules());
        for (int i = 0; rules.size() < GuardrailPolicyService.MAX_RULES; i++) {
            rules.put("custom-" + i, sizeRule());
        }
        store(rules);

        assertThat(policy.addStarterRules(UNIVERSE).rules()).hasSize(GuardrailPolicyService.MAX_RULES);
        assertThatThrownBy(() -> area.plan(scope(), starterEdit()))
                .isInstanceOfSatisfying(SettingRefusal.class,
                        r -> assertThat(r.code()).isEqualTo(ToolResponse.NO_OP_EDIT));
    }

    private void seed(int count) throws Exception {
        Map<String, GuardrailRule> rules = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            rules.put("custom-" + i, sizeRule());
        }
        store(rules);
    }

    private void store(Map<String, GuardrailRule> rules) throws Exception {
        stored.set(objectMapper.writeValueAsString(
                new GuardrailPolicyService.Document(GuardrailPolicyService.Mode.MONITOR, rules)));
    }

    private static GuardrailRule sizeRule() {
        return new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.SIZE,
                GuardrailRule.Action.FLAG, true, List.of(), List.of(), 1000, null, List.of(), null, List.of());
    }

    private static SettingScope scope() {
        return new SettingScope("user1", UNIVERSE, null);
    }

    private static SettingEdit starterEdit() {
        return new SettingEdit(SettingEdit.ADD, null, Map.of("layer", GuardrailScope.UNIVERSE, "starterRules", true));
    }
}
