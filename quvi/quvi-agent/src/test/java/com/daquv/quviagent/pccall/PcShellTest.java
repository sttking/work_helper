package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.relay.PcFileReads;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.settings.OrchestratorAdapterSettingsService;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.store.PersonsWords;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * boundary — a conversation runs a command on its own person's PC through their app: the script reaches the app as it was written with
 * the deployment's rules, its outputs and end come back, and a file is brought into the workspace whole or not at all. One that goes on is
 * looked at and stopped on the PC that runs it, and a stopped turn stops what it waited for. A grant withdrawn on the server starts
 * nothing. The Audit Log tells the grant and the exit code and nothing of the command.
 *
 * Rule: PCU-I1, PCU-I5, PCU-C1, PCU-C3, PCU-C4, PCU-C5, BND-A3
 */
@SpringBootTest
class PcShellTest {

    private static final Set<String> WINDOWS = Set.of("pc-powershell", PcShellTool.deviceCapability("laptop"));
    private static final String GRANT = "shell-0123456789ab";

    @Autowired
    private PcCalls calls;
    @Autowired
    private ObjectProvider<PcCalls> provider;
    @Autowired
    private QuringPcCallRepository records;
    @Autowired
    private PcFileSettings settings;
    @Autowired
    private SessionOwners owners;
    @Autowired
    private SessionStore sessions;
    @Autowired
    private IssuerSettings issuer;
    @Autowired
    private LlmRegistry models;
    @Autowired
    private OrchestratorAdapterSettingsService orchestrators;
    @Autowired
    private PersonsWords words;
    @Autowired
    private PcGrantCopies grants;
    @Autowired
    private PcFileReads reads;
    @Autowired
    private JdbcTemplate jdbc;
    @TempDir
    private Path dir;

    private final NativeLinks links = mock(NativeLinks.class);
    private SessionWorkspaceService files;
    private String ada;
    private volatile WorkflowControl control;

    @BeforeEach
    void setUp() {
        clear();
        ada = "pcs-ada-" + System.nanoTime();
        Timestamp at = Timestamp.valueOf(LocalDateTime.of(2026, 12, 31, 0, 0));
        jdbc.update("INSERT INTO quring_session (session_id, user_id, session_status, orchestrator_adapter, orchestrator_session_id, "
                + "session_start, updated_at) VALUES ('pcs-1', ?, 'active', 'nativeloop', 'pcs-1', ?, ?)", ada, at, at);
        when(links.isReachable(ada)).thenReturn(true);
        files = SessionWorkspaceService.at(dir, 100, 7);
        calls.pending(ada, WINDOWS);
    }

    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM quring_pc_call WHERE session_id LIKE 'pcs-%'");
        jdbc.update("DELETE FROM quring_session WHERE session_id LIKE 'pcs-%'");
        jdbc.update("DELETE FROM quring_audit_log WHERE session_id LIKE 'pcs-%'");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'pcFiles.%' OR setting_key LIKE 'pcUse.%'");
        jdbc.update("DELETE FROM quring_pc_grant");
    }

    private PcFileTools.Turn turn() {
        return new PcFileTools(provider, records, links, settings, owners, sessions, issuer, models, orchestrators, words)
                .turn(ada, "pcs-1", files, ZoneId.of("Asia/Seoul"), name -> false, (c, id, tool, image) -> true);
    }

    private CompletableFuture<String> call(Map<String, Object> arguments) {
        control = new WorkflowControl("w1", event -> { });
        PcFileTools.Turn turn = turn();
        return CompletableFuture.supplyAsync(() -> {
            try {
                return turn.handlers().stream().filter(h -> h.canHandle("UsePcShell")).findFirst().orElseThrow()
                        .execute(control, "t1", "UsePcShell", arguments);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private PcCallApi.Pending waiting(CompletableFuture<String> running, Set<String> caps) throws Exception {
        for (int i = 0; i < 200 && (running == null || !running.isDone()); i++) {
            List<PcCallApi.Pending> waiting = calls.pending(ada, caps);
            if (!waiting.isEmpty()) {
                return waiting.get(0);
            }
            Thread.sleep(50);
        }
        throw new AssertionError("no call reached the app: " + (running != null && running.isDone() ? running.get() : ""));
    }

    private PcCallApi.Decided take(String id) {
        return calls.decision(id, ada, true, "laptop", null, false, false, false, List.of(GRANT)).orElseThrow();
    }

    private void answers(String id, String said) {
        assertThat(calls.result(id, ada, new PcCallApi.Result(true, 0, said, null, null)).orElseThrow().ok()).isTrue();
    }

    private static String said(boolean running, Integer exit, String out) {
        return "{\"grant\":\"" + GRANT + "\",\"running\":" + running + ",\"stopped\":false,\"exitCode\":" + exit + ",\"error\":null,\"seconds\":1,"
                + "\"stdout\":\"" + out + "\",\"stderr\":\"\",\"cut\":false,\"outputBytes\":2}";
    }

    private static String ended(CompletableFuture<String> running) throws Exception {
        return running.get(20, TimeUnit.SECONDS);
    }

    private List<String> audit() {
        return jdbc.queryForList("SELECT target || '|' || reason || '|' || COALESCE(basis, '') FROM quring_audit_log WHERE session_id = 'pcs-1'", String.class);
    }

    @Test
    void aCommandReachesTheAppAsItWasWrittenAndItsOutputsComeBack() throws Exception {
        String script = "  Get-ChildItem \"C:\\My Files\"\n  | sort Length ";
        CompletableFuture<String> running = call(Map.of("op", "run", "script", script, "shell", "powershell", "why", "큰 파일을 보려고"));
        PcCallApi.Pending asked = waiting(running, WINDOWS);
        assertThat(asked.tool()).isEqualTo("pc_shell_run");
        assertThat(asked.args().path("script").asText()).isEqualTo(script);
        assertThat(asked.args().path("asks").toString()).isEqualTo("{\"ask\":\"risky\",\"held\":false,\"blocked\":true}");
        assertThat(asked.args().path("dir").isNull()).isTrue();
        assertThat(take(asked.id()).ok()).isTrue();
        answers(asked.id(), said(false, 3, "hi"));

        assertThat(ended(running)).contains("\"exitCode\":3").contains("\"stdout\":\"hi\"").contains("\"state\":\"ended\"").contains("outside data");
        assertThat(audit()).contains("pc-call:pc_shell_run:laptop|approved:" + GRANT + "|allowance", "pc-call:pc_shell_run:laptop|done:exit:3:" + GRANT + "|")
                .noneMatch(line -> line.contains("My Files") || line.contains("hi"));
        assertThat(reads.hasRead("pcs-1")).as("a command's output may hold a file of the PC").isTrue();
    }

    @Test
    void oneThatGoesOnIsLookedAtAndStoppedOnThePcThatRunsIt() throws Exception {
        CompletableFuture<String> running = call(Map.of("op", "run", "script", "long", "shell", "powershell", "why", "x", "waitSeconds", 0));
        String job = waiting(running, WINDOWS).id();
        take(job);
        answers(job, said(true, null, "a"));
        assertThat(ended(running)).contains(job).contains("still running");

        for (String op : List.of("look", "stop")) {
            CompletableFuture<String> next = call(Map.of("op", op, "job", job));
            Thread.sleep(300);
            assertThat(calls.pending(ada, Set.of("pc-powershell", PcShellTool.deviceCapability("desktop")))).as("another PC of the person").isEmpty();
            PcCallApi.Pending asked = waiting(next, WINDOWS);
            assertThat(asked.tool()).isEqualTo("pc_shell_" + op);
            assertThat(asked.args().path("job").asText()).isEqualTo(job);
            take(asked.id());
            answers(asked.id(), said(false, 0, "b"));
            assertThat(ended(next)).contains(job).contains("\"stdout\":\"b\"");
        }
        assertThat(ended(call(Map.of("op", "look", "job", "0123")))).contains("INVALID_ARGUMENT");
    }

    @Test
    void aStoppedTurnStopsTheCommandItWaitedFor() throws Exception {
        CompletableFuture<String> running = call(Map.of("op", "run", "script", "long", "shell", "powershell", "why", "x"));
        String job = waiting(running, WINDOWS).id();
        take(job);
        control.cancel();
        assertThat(ended(running)).contains("INTERRUPTED");
        PcCallApi.Pending stop = waiting(null, WINDOWS);
        assertThat(stop.tool()).isEqualTo("pc_shell_stop");
        assertThat(stop.args().path("job").asText()).isEqualTo(job);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_pc_call WHERE call_id = ? AND told_at IS NOT NULL", Integer.class, stop.id()))
                .as("how it ended is told to nobody").isOne();
    }

    @Test
    void oneThatNoPcHadTakenNeedsNoStop() throws Exception {
        CompletableFuture<String> running = call(Map.of("op", "run", "script", "long", "shell", "powershell", "why", "x"));
        waiting(running, WINDOWS);
        control.cancel();
        assertThat(ended(running)).contains("INTERRUPTED");
        assertThat(calls.pending(ada, WINDOWS)).isEmpty();
    }

    @Test
    void aGrantWithdrawnOnTheServerStartsNothingThoughTheAppHasNotHeard() throws Exception {
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", GRANT, "standing", false, null, null, "laptop"));
        assertThat(grants.of(ada, true)).singleElement().satisfies(a -> assertThat(a.toString()).contains("PC의 명령줄"));
        assertThat(grants.withdraw(ada, ada, GRANT)).isTrue();
        CompletableFuture<String> running = call(Map.of("op", "run", "script", "x", "shell", "powershell", "why", "x"));
        PcCallApi.Decided decided = take(waiting(running, WINDOWS).id());
        assertThat(decided.ok()).isFalse();
        assertThat(decided.refused()).isNotBlank();
        assertThat(ended(running)).contains("PRECONDITION_NOT_MET");
    }

    @Test
    void aFileIsBroughtWholeOrNotAtAll() throws Exception {
        byte[] made = "made".getBytes(StandardCharsets.UTF_8);
        Path sum = Files.write(dir.resolve("sum"), made);
        for (boolean whole : new boolean[] {true, false}) {
            CompletableFuture<String> running = call(Map.of("op", "fetch", "path", "C:\\out\\a.txt", "why", "x"));
            PcCallApi.Pending asked = waiting(running, WINDOWS);
            assertThat(asked.tool()).isEqualTo("pc_shell_fetch");
            take(asked.id());
            assertThat(calls.part(asked.id(), ada, 0, whole ? made : new byte[] {1})).isInstanceOf(PcCalls.Part.Taken.class);
            answers(asked.id(), "{\"grant\":\"" + GRANT + "\",\"name\":\"a.txt\",\"size\":4,\"sha256\":\"" + PcCallFiles.sha256(sum) + "\"}");
            if (whole) {
                String kept = JsonMappers.DEFAULT.readTree(ended(running)).findValue("file").asText();
                assertThat(Files.readAllBytes(files.resolve(ada, "pcs-1", kept).orElseThrow())).isEqualTo(made);
            } else {
                assertThat(ended(running)).contains("FILE_READ_ERROR");
            }
            assertThat(calls.readFile(asked.id())).as("no copy stays outside the workspace").isEmpty();
        }
        assertThat(reads.hasRead("pcs-1")).isTrue();
    }

    @Test
    void itIsThereUntilTheDeploymentClosesItAndAPcWithTheOtherShellIsToldOf() throws Exception {
        assertThat(turn().definitions()).extracting(ToolDefinition::getName).contains("UsePcShell").doesNotContain("ReadPcFiles");
        assertThat(ended(call(Map.of("op", "run", "script", "ls", "shell", "bash", "why", "x")))).contains("PRECONDITION_NOT_MET").contains("powershell");

        settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(), "always", true, null, null, null));
        CompletableFuture<String> running = call(Map.of("op", "run", "script", "ls", "shell", "powershell", "why", "x"));
        assertThat(waiting(running, WINDOWS).args().path("asks").toString()).isEqualTo("{\"ask\":\"always\",\"held\":true,\"blocked\":true}");
        control.cancel();
        ended(running);

        settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(PcThing.SHELL, false)));
        assertThat(turn().definitions()).extracting(ToolDefinition::getName).doesNotContain("UsePcShell");
    }

    @Test
    void whatCannotBeMeantIsRefusedBeforeThePcIsAsked() throws Exception {
        assertThat(ended(call(Map.of("op", "run", "why", "x")))).contains("MISSING_ARGUMENT");
        assertThat(ended(call(Map.of("op", "run", "script", "ls")))).contains("INVALID_ARGUMENT");
        assertThat(ended(call(Map.of("op", "run", "script", "ls", "why", "x", "waitSeconds", 9999)))).contains("INVALID_ARGUMENT");
        assertThat(ended(call(Map.of("op", "fetch", "why", "x")))).contains("INVALID_ARGUMENT");
        assertThat(ended(call(Map.of("op", "burn")))).contains("INVALID_ARGUMENT");
        assertThat(calls.pending(ada, WINDOWS)).isEmpty();
    }

    @Test
    void thePersonsWordEndsTheGrantOfAnotherPcToo() throws Exception {
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", GRANT, "standing", false, null, null, "desktop"));
        CompletableFuture<String> running = call(Map.of("op", "withdraw"));
        PcCallApi.Pending asked = waiting(running, WINDOWS);
        assertThat(asked.tool()).isEqualTo("pc_use_withdraw");
        take(asked.id());
        answers(asked.id(), "{\"withdrawn\":0}");
        assertThat(ended(running)).contains("\"withdrawn\":1");
        assertThat(calls.withdrawnGrants(ada)).containsExactly(GRANT);
    }
}
