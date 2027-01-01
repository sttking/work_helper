package com.daquv.quviagent.toolscreen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.mcp.ReusedReads;
import com.daquv.quviagent.mcpregistry.McpServerPermissions;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolImages;
import com.daquv.quviagent.runtime.tool.ToolScreenHandler;

/**
 * invariant — a Tool Screen belongs to one tool of one MCP Server: when two attached servers give a tool the same name, only
 * the one of its own server is drawn with it, by whatever name the model sees; a turn reads the attached ones when it starts,
 * and a turn that cannot read them goes on without any. Only a person who may register MCP Servers makes one.
 *
 * Rule: TSC-I1, AGH-I29
 */
class TurnToolScreensTest {

    private final ToolScreenStore store = mock(ToolScreenStore.class);
    private final Permissions permissions = mock(Permissions.class);
    private final TurnToolScreens screens = new TurnToolScreens(store, mock(ToolResultStore.class),
            permissions);

    private static McpClient offering(String... tools) {
        return new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of(tools).stream().map(t -> new McpToolSpec(t, "", Map.of())).toList();
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
                return new McpCallResult.Done("{}");
            }
        };
    }

    private ToolScreenHandler handler(McpClient upstream, String onlyServer) {
        ToolGate gate = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), AuditLog.none()).gate("ada", "conv-1", upstream);
        return screens.handler(gate, "conv-1", "ada", gate.listTools(), onlyServer, ToolImages.NONE);
    }

    @Test
    void aSharedToolNameIsDrawnOnlyForItsOwnServer() {
        when(store.attached()).thenReturn(List.of(new ToolScreenStore.Attached("erp", "ListOrders", 1),
                new ToolScreenStore.Attached("mes", "ListLines", 1)));
        McpClient both = McpServerSet.of(List.of(new McpServerSet.Member("erp", "erp.example", offering("ListOrders")),
                new McpServerSet.Member("mes", "mes.example", offering("ListOrders", "ListLines"))), null);

        ToolScreenHandler handler = handler(new ReusedReads(both, Clock.systemUTC()), null);

        assertThat(handler.canHandle("erp__ListOrders")).isTrue();
        assertThat(handler.canHandle("mes__ListOrders")).isFalse();
        assertThat(handler.canHandle("ListLines")).isTrue();
    }

    @Test
    void theOnlyServerOfADeploymentIsFoundByItsRegisteredName() {
        when(store.attached()).thenReturn(List.of(new ToolScreenStore.Attached("erp", "ListOrders", 1)));

        assertThat(handler(offering("ListOrders"), "erp").canHandle("ListOrders")).isTrue();
        assertThat(handler(offering("ListOrders"), "mes")).isNull();
    }

    @Test
    void onlyAPersonWhoMayRegisterServersMakesOne() {
        when(permissions.holds("ada", McpServerPermissions.MCP_SERVER_REGISTER)).thenReturn(true);

        assertThat(screens.makes("ada")).isTrue();
        assertThat(screens.makes("bob") || screens.makes(null)).isFalse();
    }

    @Test
    void aTurnThatCannotReadThemGoesOnWithoutAny() {
        when(store.attached()).thenThrow(new IllegalStateException("db"));

        assertThat(handler(offering("ListOrders"), "erp")).isNull();
    }
}
