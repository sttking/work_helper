package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.Elicitation;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.toolscreen.ToolResultStore;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the result of a tool with a Tool Screen is kept from the one call the model made, whole and as the server gave
 * it, for the person who started the turn, and the model is told that person sees it drawn. A call that failed, one whose
 * result could not be kept and one of a subagent leave the text the model reads as it is without a Tool Screen; a write still
 * runs once, after the same confirmation card.
 *
 * Rule: TSC-I2
 */
class ToolScreenHandlerTest {

    private record Kept(ToolResultStore.Call call, Map<String, Object> input, JsonNode content, JsonNode structured) {
    }

    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final List<McpAnswer> calls = new ArrayList<>();
    private final List<Kept> kept = new ArrayList<>();
    private final ToolResultStore results = mock(ToolResultStore.class);
    private final WorkflowControl control = new WorkflowControl("wf-1", events::add);
    private Function<McpAnswer, McpCallResult> server;
    private Relay relay;
    private ToolScreenHandler handler;

    @BeforeEach
    void setUp() {
        when(results.keep(any(), any(), any(), any())).thenAnswer(i -> {
            kept.add(new Kept(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3)));
            return true;
        });
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), AuditLog.none());
        McpClient upstream = new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of(new McpToolSpec("erp__ListOrders", "", Map.of()));
            }

            @Override
            public synchronized McpCallResult call(String toolName, Map<String, Object> args, McpAnswer answer) {
                calls.add(answer);
                return server.apply(answer);
            }
        };
        handler = new ToolScreenHandler(relay.gate("ada", "conv-1", upstream), results, "conv-1", "ada",
                Map.of("erp__ListOrders", new ToolScreenHandler.Target("erp", "ListOrders")),
                Map.of("erp__ListOrders", "ui://erp/orders"), ToolImages.NONE);
    }

    private static McpCallResult.Done orders(String text) {
        JsonNode content = JsonMappers.DEFAULT.valueToTree(List.of(Map.of("type", "text", "text", text)));
        return new McpCallResult.Done(text, JsonMappers.DEFAULT.valueToTree(Map.of("orders", List.of(1, 2))), List.of(),
                List.of(), content);
    }

    private String run(WorkflowControl by) {
        return handler.execute(by, "call-1", "erp__ListOrders", Map.of("region", "west"));
    }

    @Test
    void theResultIsKeptWholeFromTheOneCallAndTheModelIsToldThePersonSeesIt() {
        String whole = "x".repeat(400_000);
        server = answer -> orders(whole);

        String read = run(control);

        assertThat(calls).as("the tool runs once").hasSize(1);
        assertThat(kept).singleElement().satisfies(k -> {
            assertThat(k.call()).isEqualTo(new ToolResultStore.Call("conv-1", "wf-1", "call-1", "ada", "erp", "ListOrders"));
            assertThat(k.input()).containsEntry("region", "west");
            assertThat(k.content().get(0).path("text").asText()).isEqualTo(whole);
            assertThat(k.structured().path("orders")).hasSize(2);
        });
        assertThat(read.length()).as("what the model reads is still capped").isLessThan(whole.length());
        assertThat(read).contains("sees this result drawn on a screen").contains("Do not list its items again");
        assertThat(handler.keptResult("call-1")).isTrue();
        assertThat(handler.screenOf("call-1")).as("the server's own screen stands if this one is taken off")
                .isEqualTo("ui://erp/orders");
    }

    @Test
    void aFailedCallIsAsItIsWithoutAToolScreen() {
        server = answer -> {
            throw new McpClientException("boom");
        };

        String read = run(control);

        assertThat(ToolResponse.isError(read)).isTrue();
        assertThat(kept).isEmpty();
        assertThat(handler.keptResult("call-1")).isFalse();
        assertThat(handler.screenOf("call-1")).isNull();
    }

    @Test
    void aResultThatWasNotOrCouldNotBeKeptIsReadAsItIs() {
        server = answer -> orders("2 orders");
        when(results.keep(any(), any(), any(), any())).thenReturn(false).thenThrow(new IllegalStateException("db"));

        assertThat(run(control)).isEqualTo("2 orders");
        assertThat(run(control)).isEqualTo("2 orders");
        assertThat(handler.keptResult("call-1")).isFalse();
    }

    @Test
    void aSubagentsCallIsReadByItsParentSoNothingIsKept() {
        server = answer -> orders("2 orders");

        assertThat(run(control.forChild("task-1", events::add))).isEqualTo("2 orders");
        assertThat(kept).isEmpty();
    }

    @Test
    void aWriteRunsOnceAfterItsCardAndItsResultIsKept() throws Exception {
        server = answer -> answer == null ? new McpCallResult.InputRequired("confirm",
                new Elicitation(Elicitation.FORM, "Place the order", Map.of()), "state") : orders("placed");

        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> run(control));
        Entry.Confirmation card = awaitCard();
        assertThat(kept).isEmpty();
        relay.decide(card.id(), Decision.APPROVE, "ada");

        assertThat(running.get(10, TimeUnit.SECONDS)).startsWith("placed").contains("drawn on a screen");
        assertThat(calls).as("asked once, run once").hasSize(2);
        assertThat(kept).singleElement().satisfies(k -> assertThat(k.structured().path("orders")).hasSize(2));
    }

    private Entry.Confirmation awaitCard() throws Exception {
        for (int i = 0; i < 500; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no confirmation card was put up");
    }
}
