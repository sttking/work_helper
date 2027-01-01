package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.nativeloop.PromptParts;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpContext;
import com.daquv.quviagent.mcp.McpSkill;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.GateWorkflow;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.tool.BashTool;
import com.daquv.quviagent.runtime.tool.ProductSkills;
import com.daquv.quviagent.workspace.Workspace;

/**
 * invariant — what an orchestrator is told in a quring conversation is the date in the speaker's zone, their screen language, the
 * instructions of the attached servers, and the Memory and Skill list the person's Groups and organization give — the same assembly
 * the self-run loop uses; a Skill's body is held for the Skill tool and not put in the text, and what cannot be read is left out
 * without stopping the turn.
 *
 * Rule: AGH-I27, AGH-I37
 */
class OrchestratorInstructionsTest {

    private static final Instant NOW = Instant.parse("2026-12-20T15:30:00Z");

    private static final GateWorkflow TURN = new GateWorkflow() {
        public String workflowId() {
            return "turn-1";
        }

        public boolean isCancelled() {
            return false;
        }

        public void emit(OrchestratorEvent event) {
        }

        public String modelNote(String toolCallId) {
            return null;
        }
    };

    private static McpClient server(McpContext context) {
        return new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of();
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
                return new McpCallResult.Done("");
            }

            @Override
            public McpContext readContext() {
                return context;
            }
        };
    }

    private OrchestratorInstructions.Built build(TurnCustomContext.Source source, McpContext context, String language) {
        return build(source, context, language, List.of());
    }

    private OrchestratorInstructions.Built build(TurnCustomContext.Source source, McpContext context, String language,
                                                 List<ProductSkills.Skill> products) {
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.fixed(NOW, ZoneOffset.UTC), AuditLog.none());
        return new OrchestratorInstructions(source, Clock.fixed(NOW, ZoneOffset.UTC)).build("ada", null,
                ZoneId.of("Asia/Seoul"), language, relay.gate("ada", "c-1", server(context)), TURN, null, "c-1", products);
    }

    @Test
    void theConversationsRemoteServersAreToldInItsMakersTurnOnly() {
        com.daquv.quviagent.sandbox.Executor shell = org.mockito.Mockito.mock(com.daquv.quviagent.sandbox.Executor.class);
        org.mockito.Mockito.when(shell.remoteDirsPrompt("ada", "c-1")).thenReturn("remote servers: web1");
        var files = org.mockito.Mockito.mock(com.daquv.quviagent.workspace.SessionWorkspaceService.class);
        org.mockito.Mockito.when(files.isActive()).thenReturn(true);
        var workspace = new com.daquv.quviagent.adapter.Workspace(files,
                org.mockito.Mockito.mock(com.daquv.quviagent.workspace.WorkspaceExtracts.class), "ada", shell);
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.fixed(NOW, ZoneOffset.UTC), AuditLog.none());
        java.util.function.Function<String, String> told = person -> new OrchestratorInstructions(TurnCustomContext.Source.NONE,
                Clock.fixed(NOW, ZoneOffset.UTC)).build(person, null, ZoneId.of("Asia/Seoul"), null,
                        relay.gate(person, "c-1", server(McpContext.NONE)), TURN, workspace, "c-1", List.of()).text();

        assertThat(told.apply("ada")).contains("remote servers: web1");
        assertThat(told.apply("bob")).doesNotContain("remote servers: web1");
    }

    @Test
    void theConversationsFilesAreNamedInItsMakersTurnOnly() throws Exception {
        var files = org.mockito.Mockito.mock(com.daquv.quviagent.workspace.SessionWorkspaceService.class);
        org.mockito.Mockito.when(files.isActive()).thenReturn(true);
        org.mockito.Mockito.when(files.list("ada", "c-1")).thenReturn(List.of(new Workspace.Entry("salaries.xlsx", 10, null, NOW)));
        org.mockito.Mockito.when(files.partlyUnpacked("ada", "c-1")).thenReturn(java.util.Set.of());
        org.mockito.Mockito.when(files.editedByPerson("ada", "c-1")).thenReturn(java.util.Set.of());
        var workspace = new com.daquv.quviagent.adapter.Workspace(files,
                org.mockito.Mockito.mock(com.daquv.quviagent.workspace.WorkspaceExtracts.class), "ada");
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.fixed(NOW, ZoneOffset.UTC), AuditLog.none());
        java.util.function.Function<String, String> told = person -> new OrchestratorInstructions(TurnCustomContext.Source.NONE,
                Clock.fixed(NOW, ZoneOffset.UTC)).build(person, null, ZoneId.of("Asia/Seoul"), null,
                        relay.gate(person, "c-1", server(McpContext.NONE)), TURN, workspace, "c-1", List.of()).text();

        assertThat(told.apply("ada")).contains("salaries.xlsx");
        assertThat(told.apply("bob")).doesNotContain("salaries.xlsx");
    }

    @Test
    void theSizeAResultFileMayHaveIsToldBeforeOneIsMade() {
        var files = org.mockito.Mockito.mock(com.daquv.quviagent.workspace.SessionWorkspaceService.class);
        org.mockito.Mockito.when(files.isActive()).thenReturn(true);
        org.mockito.Mockito.when(files.maxFileBytes(org.mockito.ArgumentMatchers.anyString())).thenReturn(10_485_760L);
        var workspace = new com.daquv.quviagent.adapter.Workspace(files,
                org.mockito.Mockito.mock(com.daquv.quviagent.workspace.WorkspaceExtracts.class), "ada");
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.fixed(NOW, ZoneOffset.UTC), AuditLog.none());

        String text = new OrchestratorInstructions(TurnCustomContext.Source.NONE, Clock.fixed(NOW, ZoneOffset.UTC)).build("ada", null,
                ZoneId.of("Asia/Seoul"), null, relay.gate("ada", "c-1", server(McpContext.NONE)), TURN, workspace, "c-1", List.of()).text();

        assertThat(text).contains("larger than 10485760 bytes (10.0 MB) does not reach the person");
    }

    // Claude Code 와 Codex 가 받는 지시다.
    @Test
    void aMissingToolForAScreenActionIsToldAsAGapNotAsInability() {
        assertThat(build(TurnCustomContext.Source.NONE, McpContext.NONE, null).text()).contains(PromptParts.PARITY);
    }

    @Test
    void howAVoiceRequestIsAnsweredIsToldOnce() {
        assertThat(build(TurnCustomContext.Source.NONE, McpContext.NONE, null).text()).containsOnlyOnce(PromptParts.VOICE);
    }

    // 안내가 가리키는 폴더가 서버가 답에 붙이지 않는 그 폴더다 — 자체 루프는 Bash 의 설명으로 듣는다.
    @Test
    void theFolderForTheAgentsOwnNotesIsTheOneTheServerDoesNotAttach() {
        String folder = Workspace.OUTPUT_DIR + "/" + Workspace.NOTES_DIR + "/";

        assertThat(build(TurnCustomContext.Source.NONE, McpContext.NONE, null).text()).contains("`" + folder + "`");
        assertThat(BashTool.definition().getDescription()).contains(folder);
        assertThat(Workspace.isResult(folder + "TODO.md")).isFalse();
        assertThat(Workspace.isResult("outputs/TODO.md")).isTrue();
        assertThat(Workspace.isResult("outputs/Work/working-notes/TODO.md")).isTrue();
    }

    @Test
    void theDateIsTheSpeakersAndTheLanguageIsTheirScreens() {
        String text = build(TurnCustomContext.Source.NONE, McpContext.NONE, "ko").text();

        assertThat(text).contains("Today's date: 20261221").contains("Korean");
    }

    @Test
    void theServersInstructionsAndTheMemoryAndTheSkillListStandInTheTextAndOnlyTheListNotTheBody() {
        TurnCustomContext held = new TurnCustomContext(
                List.of(new TurnCustomContext.Item("Company", null, "We close the books on the 5th.")), List.of(),
                List.of(new TurnCustomContext.Item("Mine", null, "Call me Ada.")),
                List.of(new TurnCustomContext.Item("Month end", "When asked about the month-end close", "STEP ONE: ...")),
                List.of(), List.of());
        McpContext served = new McpContext("Write numbers with a thousands separator.",
                List.of(new McpSkill("Sales review", "When asked for a sales review", "skill://sales")), 0);

        OrchestratorInstructions.Built built = build((person, universe) -> held, served, null);

        assertThat(built.text()).contains("Write numbers with a thousands separator.").contains("We close the books on the 5th.")
                .contains("Call me Ada.").contains("Month end").contains("When asked about the month-end close")
                .contains("Sales review");
        assertThat(built.text()).as("a Skill's body is not in the text").doesNotContain("STEP ONE");
        assertThat(built.held()).extracting(h -> h.name()).containsExactly("Month end");
        assertThat(built.loadable()).containsExactlyInAnyOrder("Month end", "Sales review");
    }

    @Test
    void aProductSkillTheTurnsToolsCanRunStandsInTheListWithItsConditionAndItsBodyStaysOut() {
        ProductSkills.Skill canvas = ProductSkills.ALL.get(0);

        OrchestratorInstructions.Built built = build(TurnCustomContext.Source.NONE, McpContext.NONE, null, List.of(canvas));

        assertThat(built.text()).contains(canvas.name()).contains("When the user asks to make or fix a report");
        assertThat(built.text()).doesNotContain("window.quvi.endpoint");
        assertThat(built.loadable()).contains(canvas.name());
    }

    @Test
    void whatCannotBeReadIsLeftOutAndTheTextStillStands() {
        TurnCustomContext.Source broken = (person, universe) -> {
            throw new IllegalStateException("the store is down");
        };

        OrchestratorInstructions.Built built = build(broken, McpContext.NONE, null);

        assertThat(built.text()).startsWith("You are working inside a service");
        assertThat(built.held()).isEmpty();
    }
}
