package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — turning the * rule off through the agent while enabled rules with no strength of their own follow
 * it writes nothing and names those rules until the call says the operator agreed; turning it on, or off with no rule
 * following it, does not ask; and the agent's * rule row says how many rules follow it.
 *
 * Rule: DR-C2
 */
class DecodingRuleAnyOffAsksTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long VERSION = 7L;
    private static final DecodingRuleTargetDto STATUS = new DecodingRuleTargetDto(3L, null, "sales", "orders", "status");
    private static final DecodingRuleTargetDto REGION = new DecodingRuleTargetDto(3L, null, "sales", "orders", "region");
    private static final DecodingRuleTargetDto CHANNEL = new DecodingRuleTargetDto(3L, null, "sales", "orders", "channel");

    private final DecodingRuleService rules = mock(DecodingRuleService.class);
    private DecodingRuleEditHandler edit;
    private AgentState state;

    @BeforeEach
    void setUp() {
        edit = new DecodingRuleEditHandler(rules, null);
        state = new AgentState();
        state.setUserId("user1");
        state.setVersionId(VERSION);
        when(rules.update(any(), anyLong(), any())).thenAnswer(inv -> {
            DecodingRuleDto patch = inv.getArgument(2);
            DecodingRuleDto saved = star(true);
            saved.setEnabled(patch.getEnabled());
            saved.setParams(patch.getParams());
            return saved;
        });
    }

    @Test
    void turningStarOffWithFollowersNamesThemAndWritesNothing() throws Exception {
        rulesAre(star(true), rule(21L, STATUS, "Orders.status", true, null), rule(22L, REGION, "Orders.region", true, "3"),
                rule(23L, CHANNEL, "Orders.channel", false, null));

        JsonNode res = editStar(Map.of("column", "*", "enabled", false));

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(res.path("error").path("message").asText()).contains("Orders.status")
                .doesNotContain("Orders.region").doesNotContain("Orders.channel").contains("stopFollowers");
        verify(rules, never()).update(any(), anyLong(), any());
    }

    @Test
    void turningStarOffOnceTheOperatorAgreedWritesAndSaysHowManyFollow() throws Exception {
        rulesAre(star(true), rule(21L, STATUS, "Orders.status", true, null));

        JsonNode res = editStar(Map.of("column", "*", "enabled", false, "stopFollowers", true));

        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").path("enabled").asBoolean()).isFalse();
        assertThat(res.path("data").path("followers").asInt()).isEqualTo(1);
    }

    @Test
    void turningStarOffWithNoFollowerDoesNotAsk() throws Exception {
        rulesAre(star(true), rule(22L, REGION, "Orders.region", true, "3"));

        JsonNode res = editStar(Map.of("column", "*", "enabled", false));

        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").path("followers").asInt()).isZero();
    }

    @Test
    void turningStarOnDoesNotAsk() throws Exception {
        rulesAre(star(false), rule(21L, STATUS, "Orders.status", true, null));

        JsonNode res = editStar(Map.of("column", "*", "enabled", true));

        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").path("followers").asInt()).isEqualTo(1);
    }

    private JsonNode editStar(Map<String, Object> args) throws Exception {
        Map<String, Object> withOp = new HashMap<>(args);
        withOp.put("op", "edit");
        return MAPPER.readTree(whenSuccess("EditDecodingRules", edit.execute(state, "EditDecodingRules", withOp)));
    }

    private void rulesAre(DecodingRuleDto... all) {
        when(rules.list(eq(VERSION))).thenReturn(List.of(all));
    }

    private static DecodingRuleDto star(boolean enabled) {
        return DecodingRuleDto.builder().id(20L).targetKey(DecodingRule.ANY_TARGET).enabled(enabled)
                .params(Map.of("strength", "5")).build();
    }

    private static DecodingRuleDto rule(long id, DecodingRuleTargetDto target, String name, boolean enabled,
                                        String strength) {
        return DecodingRuleDto.builder().id(id).target(target).targetKey("3|sales|orders|" + target.columnName())
                .semanticName(name).physicalName("sales.orders." + target.columnName()).enabled(enabled)
                .params(strength == null ? Map.of() : Map.of("strength", strength)).build();
    }
}
