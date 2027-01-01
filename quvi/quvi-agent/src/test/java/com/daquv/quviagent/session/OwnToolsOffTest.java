package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.ops.DesktopLogTools;
import com.daquv.quviagent.pccall.PcFileTools;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.webpage.WebPages;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.runtime.tool.websearch.WebSearchBackend;

/**
 * invariant — what the deployment or a Group turned off is turned off in the orchestrator's own tools too, turn by turn: its own web
 * search stands only while the deployment's choice does, and where that choice is an attached server's tool the search goes through
 * SearchWeb alone. Its own way to open a web address, which cannot ask the person, gives way to FetchWeb once the conversation has
 * read a file of the PC, and from the start of a turn that can read one. What a Group asks first is off among its own tools, which
 * cannot ask, and the relay's tool for the same work asks the person before each call. Its own reading of images is off while image
 * attachment is closed to the turn's person.
 *
 * Rule: BND-I1, PCF-I14, AGH-I42, PID-I31, WS-I7, AGH-I31, SBX-I9
 */
class OwnToolsOffTest {

    private boolean on;
    private String mcpTool;
    private boolean readPcFiles;
    private boolean canReadPcFiles;
    private boolean imagesOpen = true;
    private final List<String> cards = new CopyOnWriteArrayList<>();

    private final WebSearch search = new WebSearch() {
        @Override
        public boolean on() {
            return on;
        }

        @Override
        public String mcpTool() {
            return mcpTool;
        }

        @Override
        public WebSearchBackend backend(ToolGate gate, String workflowId) {
            throw new UnsupportedOperationException();
        }
    };

    private static final McpClient SERVER = new McpClient() {
        @Override
        public List<McpToolSpec> listTools() {
            return List.of(new McpToolSpec("find_web", "", Map.of()));
        }

        @Override
        public McpCallResult call(String tool, Map<String, Object> arguments, McpAnswer answer) {
            throw new UnsupportedOperationException();
        }
    };

    private RelayTools tools(Set<String> groupOff) {
        return tools(groupOff, false);
    }

    private RelayTools tools(Set<String> groupOff, boolean appScreen) {
        return tools(groupOff, appScreen, relay(), Set.of());
    }

    private Relay relay() {
        Relay relay = new Relay();
        relay.pcFileReads(session -> readPcFiles);
        return relay;
    }

    private RelayTools tools(Set<String> groupOff, boolean appScreen, Relay relay, Set<String> asksFirst) {
        PcFileTools pcFiles = mock(PcFileTools.class);
        when(pcFiles.turn(any(), any(), any(), any(), any(), any())).thenReturn(new PcFileTools.Turn(canReadPcFiles, List.of(), List.of()));
        DesktopLogTools desktop = mock(DesktopLogTools.class);
        when(desktop.files()).thenReturn(pcFiles);
        RelayTools.Services services = new RelayTools.Services(null, null, null, desktop, null, null, null, null, null, p -> false,
                (p, u) -> imagesOpen && "ada".equals(p), 0, 0, 5, 0, search, new WebPages(1_000, 1 << 20),
                TurnCustomContext.Source.NONE);
        ToolGate gate = relay.gate("ada", "c-1", SERVER, new ToolRules(groupOff, asksFirst));
        WorkflowControl turn = new WorkflowControl("w-1", event -> {
            if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation card) {
                cards.add(card.tool());
                new Thread(() -> relay.decide(card.id(), Decision.REJECT, "ada")).start();
            }
        });
        return new RelayTools(services, "ada", null, ZoneId.of("UTC"), gate, () -> turn, null, "c-1",
                groupOff::contains, groupOff::contains, null,
                products -> OrchestratorInstructions.Built.EMPTY, List::of, () -> { }, appScreen);
    }

    private static List<String> names(RelayTools tools) {
        return tools.specs().stream().map(McpToolSpec::name).toList();
    }

    @Test
    void theOrchestratorsOwnSearchFollowsTheDeploymentsChoiceAtOnce() {
        RelayTools turn = tools(Set.of());
        assertThat(turn.ownToolsOff()).containsExactly("SearchWeb");

        on = true;
        assertThat(turn.ownToolsOff()).isEmpty();
        assertThat(names(turn)).as("its own search does the work").doesNotContain("SearchWeb");
    }

    @Test
    void aSearchThroughAnAttachedServersToolIsSearchWebAndNeitherTheOrchestratorsOwnNorTheToolItself() {
        on = true;
        mcpTool = "find_web";

        RelayTools turn = tools(Set.of());

        assertThat(turn.ownToolsOff()).containsExactly("SearchWeb");
        assertThat(names(turn)).contains("SearchWeb");
        assertThat(turn.hides("find_web")).isTrue();
        assertThat(names(tools(Set.of("SearchWeb")))).as("a Group still turns it off").doesNotContain("SearchWeb");
    }

    @Test
    void whatAGroupTurnsOffIsOffInTheOrchestratorsOwnToolsAndANameItDoesNotBringIsNotPassedOn() {
        on = true;

        assertThat(tools(Set.of("Bash", "delegate", "AskData")).ownToolsOff()).containsExactlyInAnyOrder("Bash", "delegate");
    }

    @Test
    void closingImageAttachmentToThePersonTakesTheOrchestratorsOwnImageReadingAtOnce() {
        on = true;
        RelayTools turn = tools(Set.of());
        assertThat(turn.ownToolsOff()).isEmpty();

        imagesOpen = false;
        assertThat(turn.ownToolsOff()).containsExactly("view");
    }

    @Test
    void whatAGroupAsksFirstLeavesTheOrchestratorsOwnToolsAndSearchingAndOpeningAddressesAskAtTheRelay() {
        on = true;
        RelayTools turn = tools(Set.of(), false, relay(), Set.of("Bash", "SearchWeb", "FetchWeb"));

        assertThat(turn.ownToolsOff()).containsExactlyInAnyOrder("Bash", "SearchWeb", "FetchWeb");
        assertThat(names(turn)).contains("SearchWeb", "FetchWeb");
        assertThat(turn.call("t1", "SearchWeb", Map.of("query", "a"))).as("rejected, so the backend is never reached")
                .contains("CONFIRMATION_REJECTED");
        assertThat(cards).containsExactly("SearchWeb");
    }

    @Test
    void anOrchestratorsCallWithAnArgumentTheToolDoesNotHaveIsRefusedBeforeItRuns() {
        on = true;
        mcpTool = "find_web";

        assertThat(tools(Set.of()).call("t1", "SearchWeb", Map.of("query", "a", "lang", "ko")))
                .contains("INVALID_ARGUMENT").contains("'lang'");
    }

    @Test
    void afterAPcFileWasReadAddressesAreOpenedOnlyByTheToolThatAsks() {
        on = true;
        assertThat(names(tools(Set.of()))).doesNotContain("FetchWeb");

        readPcFiles = true;
        RelayTools turn = tools(Set.of());
        assertThat(turn.ownToolsOff()).containsExactly("FetchWeb");
        assertThat(names(turn)).contains("FetchWeb");

        on = false;
        assertThat(turn.ownToolsOff()).as("its own search and fetch are both off").containsExactly("SearchWeb");
        assertThat(names(turn)).doesNotContain("FetchWeb");
    }

    @Test
    void aTurnThatCanReadPcFilesOpensAddressesByTheToolThatAsksFromItsStart() {
        on = true;
        canReadPcFiles = true;

        RelayTools turn = tools(Set.of());

        assertThat(turn.ownToolsOff()).containsExactly("FetchWeb");
        assertThat(names(turn)).contains("FetchWeb");
    }

    @Test
    void aTurnOpenedFromAnAppsScreenReachesThatAppWithoutAWorkspace() {
        assertThat(names(tools(Set.of(), true))).contains("ControlCanvas");
        assertThat(names(tools(Set.of(), false))).doesNotContain("ControlCanvas");
    }
}
