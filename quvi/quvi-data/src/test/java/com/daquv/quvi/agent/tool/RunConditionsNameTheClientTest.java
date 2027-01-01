package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.EvalRunConditionDto.Client;

/**
 * Purpose: invariant — two runs' conditions differ when one was answered by an outside agent and the other by the server,
 * or when the client's name, version, model or effort differ; two server-driven runs carry no client and compare as
 * they always did, whether they ran sequentially or continuously.
 *
 * Rule: TI-I102
 */
class RunConditionsNameTheClientTest {

    private static final Client CLIENT = new Client("claude-code", "2.1.0", "model-a", "high");

    @Test
    void twoServerDrivenRunsCompareAsBefore() {
        Map<String, Object> diff = EvalResultShape.conditionDiff(server("sequential"), server("continuous"));

        assertThat(diff).isEmpty();
    }

    @Test
    void anAgentDrivenRunDiffersFromAServerDrivenOne() {
        Map<String, Object> diff = EvalResultShape.conditionDiff(agent(CLIENT), server("continuous"));

        assertThat(diff).containsEntry("mode", List.of("serverDriven", "agentDriven"));
        assertThat(diff).containsKeys("client.name", "client.model");
    }

    @Test
    void eachClientFieldIsCompared() {
        assertThat(EvalResultShape.conditionDiff(agent(CLIENT), agent(CLIENT))).isEmpty();
        assertThat(EvalResultShape.conditionDiff(agent(new Client("other", "2.1.0", "model-a", "high")),
                agent(CLIENT))).containsOnlyKeys("client.name");
        assertThat(EvalResultShape.conditionDiff(agent(new Client("claude-code", "2.2.0", "model-a", "high")),
                agent(CLIENT))).containsOnlyKeys("client.version");
        assertThat(EvalResultShape.conditionDiff(agent(new Client("claude-code", "2.1.0", "model-b", "high")),
                agent(CLIENT))).containsEntry("client.model", List.of("model-a", "model-b"));
        assertThat(EvalResultShape.conditionDiff(agent(new Client("claude-code", "2.1.0", "model-a", "low")),
                agent(CLIENT))).containsOnlyKeys("client.effort");
    }

    @Test
    void aRunsListedConditionsNameItsClientOnlyWhenAnAgentAnswered() {
        assertThat(EvalResultShape.conditionsOf(server("continuous"))).doesNotContainKeys("mode", "client");
        assertThat(EvalResultShape.conditionsOf(agent(CLIENT))).containsEntry("mode", "agentDriven")
                .containsKey("client");
    }

    private static EvalRunConditionDto server(String mode) {
        return EvalRunConditionDto.builder().llmModelName("m").mode(mode).build();
    }

    private static EvalRunConditionDto agent(Client client) {
        return EvalRunConditionDto.builder().mode(EvalRunConditionDto.MODE_AGENT_DRIVEN).client(client).build();
    }
}
