package com.daquv.quviagent.adapter.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.relay.RelaySettings;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — inside the wall Codex keeps its own shell, file and sub-agent tools and meets quring's tools through the relay with the
 * turn's token; only the login files and this thread's rollout go into the container and come back, never another conversation's.
 *
 * Rule: AGH-I30, SBX-I9, SBX-I12, PCF-I14
 */
class CodexInWallTest {

    @TempDir
    Path home;

    @Test
    void theWallConfigKeepsCodexsOwnToolsOnAndSwitchesOffOnlyWhatReachesOutOfTheWall() {
        JsonNode config = CodexConfig.inWall("https://relay.internal:8443/mcp-relay", "qrt1.token", Set.of());

        JsonNode features = config.path("features");
        for (String own : new String[] {"shell_tool", "unified_exec", "multi_agent", "view_image"}) {
            assertThat(features.has(own)).as(own + " is not switched off").isFalse();
        }
        for (String off : new String[] {"apps", "plugins", "hooks", "memories", "computer_use", "browser_use"}) {
            assertThat(features.path(off).asBoolean(true)).as(off).isFalse();
        }
        assertThat(config.path("mcp_servers").path(CodexItems.RELAY).path("url").asText())
                .isEqualTo("https://relay.internal:8443/mcp-relay");
        assertThat(config.path("mcp_servers").path(CodexItems.RELAY).path("http_headers").path("Authorization").asText())
                .isEqualTo("Bearer qrt1.token");
        assertThat(config.has("web_search")).isFalse();
        assertThat(config.path("shell_environment_policy").path("inherit").asText()).isEqualTo("all");
        assertThat(config.path("shell_environment_policy").path("ignore_default_excludes").asBoolean())
                .as("the conversation's remote-call token reaches the shell although its name says TOKEN").isTrue();
    }

    // incident 2026-12-24: Codex gives up on a tool call after five minutes while a confirmation card stands for thirty, so a write approved
    // late was done and the model was told it had failed.
    @Test
    void aCallToTheRelayMayLastLongerThanAConfirmationCardStands() {
        for (JsonNode config : new JsonNode[] {CodexConfig.inWall("https://relay.internal:8443/mcp-relay", "t", Set.of()),
                CodexConfig.relayOnly("http://127.0.0.1:8020/mcp-relay", "t")}) {
            assertThat(config.path("mcp_servers").path(CodexItems.RELAY).path("tool_timeout_sec").asLong())
                    .isGreaterThan(RelaySettings.DEFAULT.confirmationTtl().toSeconds());
        }
    }

    @Test
    void codexKeepsItsOwnPlanBecauseTheRelayOffersNone() {
        JsonNode config = CodexConfig.inWall("https://relay.internal:8443/mcp-relay", "t", Set.of());

        assertThat(config.path("tools").path("update_plan").path("enabled").asBoolean()).isTrue();
    }

    // incident #12466: without the switch Codex refuses its own question tool, and a question never became a card.
    @Test
    void codexMayAskThePersonInsideTheWall() {
        JsonNode config = CodexConfig.inWall("https://relay.internal:8443/mcp-relay", "t", Set.of());

        assertThat(config.path("features").path("default_mode_request_user_input").asBoolean()).isTrue();
    }

    @Test
    void aToolTurnedOffTakesCodexsOwnToolForTheSameWorkWithIt() {
        JsonNode config = CodexConfig.inWall("https://relay.internal:8443/mcp-relay", "t",
                Set.of("SearchWeb", "Bash", "delegate", "AskData"));

        assertThat(config.path("web_search").asText()).isEqualTo("disabled");
        for (String off : new String[] {"shell_tool", "unified_exec", "multi_agent_v2"}) {
            assertThat(config.path("features").path(off).asBoolean(true)).as(off).isFalse();
        }
        assertThat(config.path("agents").path("enabled").asBoolean(true)).isFalse();
    }

    @Test
    void imagesClosedToThePersonTakeCodexsOwnImageReadingAndNothingElse() {
        JsonNode config = CodexConfig.inWall("https://relay.internal:8443/mcp-relay", "t", Set.of("view"));

        assertThat(config.path("features").path("view_image").asBoolean(true)).isFalse();
        assertThat(config.path("features").has("shell_tool")).isFalse();
    }

    // Its one web tool both searches and opens addresses, and opening one there asks nobody.
    @Test
    void turningOffOnlyTheOpeningOfAddressesTakesCodexsWholeWebToolAndNothingElse() {
        JsonNode config = CodexConfig.inWall("https://relay.internal:8443/mcp-relay", "t", Set.of("FetchWeb"));

        assertThat(config.path("web_search").asText()).isEqualTo("disabled");
        assertThat(config.path("features").has("shell_tool")).isFalse();
        assertThat(config.has("agents")).isFalse();
    }

    @Test
    void theHostConfigStillTurnsEveryToolOffForAnOrchestratorOutsideTheWall() {
        JsonNode config = CodexConfig.relayOnly("http://127.0.0.1:8020/mcp-relay", null);

        assertThat(config.path("features").path("shell_tool").asBoolean(true)).isFalse();
        assertThat(config.has("mcp_servers")).as("no token, no relay").isFalse();
    }

    // The account is shared by many people's conversations: what the model's code writes here must not reach the next one.
    @Test
    void ofTheTopLevelOnlyTheCredentialFileComesBack() {
        CodexHome home = new CodexHome(this.home, () -> "mine-1");

        assertThat(home.takesBack("auth.json")).isTrue();
        assertThat(List.of("config.toml", "AGENTS.md", "hooks.json", "auth.json.bak", "planted.sh")).noneMatch(home::takesBack);
    }

    @Test
    void onlyThisThreadsRolloutAndTheTopLevelLoginFilesGoInAndBack() throws Exception {
        Files.writeString(home.resolve("auth.json"), "{}");
        Path day = Files.createDirectories(home.resolve("sessions/2026/12/20"));
        Files.writeString(day.resolve("rollout-2026-12-20T00-00-00-mine-1.jsonl"), "a");
        Files.writeString(day.resolve("rollout-2026-12-20T00-00-00-theirs-2.jsonl"), "b");
        CodexHome codex = new CodexHome(home, () -> "mine-1");

        assertThat(codex.filesIn()).containsExactlyInAnyOrder("auth.json",
                "sessions/2026/12/20/rollout-2026-12-20T00-00-00-mine-1.jsonl");
        assertThat(codex.takesBack("auth.json")).isTrue();
        assertThat(codex.takesBack("sessions/2026/12/20/rollout-2026-12-20T00-00-00-mine-1.jsonl")).isTrue();
        assertThat(codex.takesBack("sessions/2026/12/20/rollout-2026-12-20T00-00-00-theirs-2.jsonl")).isFalse();
        assertThat(codex.takesBack("sessions/../auth.json")).isFalse();
        assertThat(codex.takesBack("planted/rollout-x-mine-1.jsonl")).isFalse();
        assertThat(new CodexHome(home, () -> null).filesIn()).containsExactly("auth.json");
    }
}
