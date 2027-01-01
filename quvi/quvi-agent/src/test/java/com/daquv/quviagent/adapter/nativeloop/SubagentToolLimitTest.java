package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.tool.Toolbox;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.loop.LoopBudget;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.subagent.DelegateTool;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * Purpose: invariant — a subagent's tool call runs under the turn's own tool-call time limit, not under a fixed one, so an
 * inherited tool that was told that limit is not cut at another.
 *
 * Rule: AGH-I36
 */
class SubagentToolLimitTest {

    private static final ToolHandler STUCK = new ToolHandler() {
        @Override
        public boolean canHandle(String toolName) {
            return "stuck".equals(toolName);
        }

        @Override
        public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments)
                throws InterruptedException {
            new CountDownLatch(1).await();
            return "never";
        }
    };

    @Test
    void aSubagentsToolCallIsCutAtTheTurnsLimit() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenTool("s1", "stuck", Map.of())
                .then(req -> LlmResponse.ofText("child saw: " + ScriptedLlm.toolResults(req).get(0), "raw"));
        ToolDefinition stuck = ToolDefinition.builder().name("stuck").description("Never returns.")
                .parameters(Map.of("type", "object", "properties", Map.of())).build();
        DelegateTool delegate = new DelegateTool(new DelegateTool.Config(() -> llm, new ContextCompactor(older -> "summary"),
                100_000, List.of(stuck), List.of(STUCK), null, "You are a subagent", LoopBudget.root(10, null), e -> { }, 1, 30,
                new ToolSupervisor.Limits(Duration.ofMillis(300), Duration.ofMillis(100)), null, null));

        String result = delegate.execute(new WorkflowControl("w1", e -> { }), "d1", DelegateTool.NAME,
                Map.of("task", "call stuck"));

        assertThat(result).contains("child saw").contains(ToolResponse.TOOL_TIMEOUT);
    }

    /** A tool that waits for a person says how long itself: what they answered late is not lost to the limit. */
    @Test
    void aToolThatStatesItsOwnWaitIsNotCutBeforeIt() {
        ToolHandler patient = new ToolHandler() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public Duration waits() {
                return Duration.ofSeconds(20);
            }

            @Override
            public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) throws Exception {
                Thread.sleep(700);
                return "answered";
            }
        };
        ToolCall call = ToolCall.builder().id("p1").name("patient").arguments(Map.of()).build();
        Toolbox tools = new Toolbox(List.of(), List.of(patient));
        WorkflowControl control = new WorkflowControl("w1", e -> { });

        assertThat(new ToolSupervisor(new ToolSupervisor.Limits(Duration.ofMillis(300), Duration.ofMillis(100)))
                .run(control, e -> { }, call, tools.waits(call), () -> answer(patient, control)).result()).isEqualTo("answered");
    }

    private static String answer(ToolHandler tool, WorkflowControl control) {
        try {
            return tool.execute(control, "p1", "patient", Map.of());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
