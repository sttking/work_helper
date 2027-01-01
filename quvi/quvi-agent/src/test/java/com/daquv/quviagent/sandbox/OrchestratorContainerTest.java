package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.process.ProcessSpec;
import com.daquv.quviagent.adapter.process.SessionProcess;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — the container of an orchestrator that brings tools of its own is closed like every other, but its volume is its
 * working directory and is writable throughout, it runs the orchestrator's image, and it meets its model provider through the
 * proxy the deployment names; what that does not carry goes the way the standard container's does. Its shell is given what the standard container's is — the profile's variables, the remote-call door, the
 * package mirror, the network through the PC — and nothing of it moves the orchestrator off its provider or account. A conversation's container keeps the kind it was made as unless asked otherwise, so a shell call
 * never turns it back into the standard one. The account's login files go into the volume as a tar before the channel opens and
 * come back when it closes, and only the names the orchestrator allows come back — and of those only what changed in the container,
 * so a login another conversation refreshed is not put back to the old one. Its turn counts as a use of the
 * conversation's files.
 *
 * Rule: SBX-I3, SBX-I12, SBX-I14, SBX-I15, SBX-I18, AGH-C10g, AGH-I22, AGH-I30, CFL-I6
 */
class OrchestratorContainerTest {

    private static final SandboxSettings OWN = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256,
            "64m", Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), false,
            "wall", "", "orch:1", "http://proxy.internal:3128");

    @TempDir
    Path dir;

    private Path fake;
    private SessionWorkspaceService files;
    private final FakeDocker docker = new FakeDocker();
    private final FakeVolumeFiles volumes = new FakeVolumeFiles();
    private final TestClock clock = new TestClock(Instant.parse("2026-12-20T00:00:00Z"));

    /** The orchestrator's account directory: two login files the orchestrator takes back and one it does not. */
    private static class Home implements OrchestratorHome {
        private final Path host;

        Home(Path host) {
            this.host = host;
        }

        @Override
        public Path hostDir() {
            return host;
        }

        @Override
        public String containerDir() {
            return "/work/.orchestrator/claude";
        }

        @Override
        public String keeper() {
            return "/opt/keeper.js";
        }

        @Override
        public List<String> filesIn() {
            return List.of(".credentials.json", "settings.json", "projects/p/rec1.jsonl");
        }

        @Override
        public boolean takesBack(String name) {
            return name.equals(".credentials.json") || name.equals("projects/p/rec1.jsonl");
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        fake = dir.resolve("docker");
        Files.writeString(fake, "#!/bin/sh\ncat\n");
        Files.setPosixFilePermissions(fake, PosixFilePermissions.fromString("rwxr-xr-x"));
        files = SessionWorkspaceService.at(dir.resolve("ws"), 1 << 20, 7);
    }

    private ContainerExecutor executor(SandboxSettings settings) {
        return new ContainerExecutor(files, docker, volumes, settings, new InMemorySandboxRecords(),
                new AgentInstance("a", "b"), clock);
    }

    private SandboxSettings withDocker(SandboxSettings s, String binary) {
        return new SandboxSettings(s.tier(), binary, s.image(), s.memory(), s.cpus(), s.pidsLimit(), s.tmpSize(), s.idleTtl(),
                s.stoppedTtl(), s.user(), s.connection(), s.shared(), s.network(), s.packageMirror(),
                s.orchestratorImage(), s.providerProxy());
    }

    @Test
    void theOwnToolsContainerIsClosedLikeTheRestButItsVolumeIsWritableThroughoutAndItReachesOnlyTheProxy() {
        List<String> run = ContainerArgs.run("quvi-sbx-c1", "c1", OWN, SandboxEnvironment.standard(OWN), "1000:1000", true);

        assertThat(run).containsSubsequence("--network", "wall", "--read-only", "--cap-drop", "ALL");
        assertThat(run).containsSubsequence("--security-opt", "no-new-privileges");
        assertThat(run).containsSubsequence("--label", ContainerArgs.LABEL_KIND + "=own");
        assertThat(run.get(run.size() - 1)).isEqualTo("orch:1");
        List<String> mounts = new ArrayList<>();
        for (int i = 0; i < run.size() - 1; i++) {
            if (run.get(i).equals("--mount")) {
                mounts.add(run.get(i + 1));
            }
        }
        assertThat(mounts).containsExactly("type=volume,src=quvi-sbx-c1,dst=/work");
        assertThat(run).containsSubsequence("-e", "HTTPS_PROXY=http://proxy.internal:3128");
        assertThat(run).contains("NO_PROXY=localhost,127.0.0.1");
        assertThat(run).containsSubsequence("-e", "HOME=/work/.orchestrator/home");
        assertThat(run).noneMatch(a -> a.contains("docker.sock"));
    }

    @Test
    void theOwnToolsContainerBypassesTheProviderProxyForTheRelayMirrorAndDirectHosts() {
        SandboxSettings withRelay = new SandboxSettings(SandboxTier.TIER_1, "docker", "standard:1", "1g", "1", 256, "64m",
                Duration.ofMinutes(10), Duration.ofDays(1), "", DockerConnection.local(), false, "sbx-net",
                "http://10.178.0.44:8080", "orch:1", "http://10.178.0.94:3128", "", "github.daquv.com", "",
                "http://10.178.0.93:8021/mcp-relay");
        List<String> run = ContainerArgs.run("quvi-sbx-c1", "c1", withRelay, SandboxEnvironment.standard(withRelay), "1000:1000", true);

        assertThat(run).contains("NO_PROXY=localhost,127.0.0.1,10.178.0.93,10.178.0.44,github.daquv.com");
        assertThat(run).contains("no_proxy=localhost,127.0.0.1,10.178.0.93,10.178.0.44,github.daquv.com");
        assertThat(ContainerArgs.layoutOfOwn(withRelay)).isNotEqualTo(ContainerArgs.layoutOfOwn(OWN));
    }

    private static final SandboxSettings WITH_DOORS = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m",
            Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), false, "wall",
            "http://mirror.internal:8080", "orch:1", "http://proxy.internal:3128", "ws://10.0.0.5:8031", "github.example",
            "http://10.0.0.5:8032", "http://10.0.0.5:8021/mcp-relay");

    private static SandboxEnvironment profile(Map<String, String> env) {
        return SandboxEnvironment.of(WITH_DOORS, new SandboxProfile("p1", "java", "", "jvm:1", env, Map.of("MVN_MIRROR", "{mirror}/maven")));
    }

    private static List<String> shellNames(List<String> run) {
        return run.stream().filter(a -> a.startsWith("QUVI_SHELL_ENV=")).findFirst()
                .map(a -> List.of(a.substring("QUVI_SHELL_ENV=".length()).split(","))).orElse(List.of());
    }

    @Test
    void theOrchestratorsShellIsGivenWhatTheStandardOneIs_theProfileTheRemoteDoorAndTheMirror() {
        List<String> run = ContainerArgs.run("n", "c1", WITH_DOORS, profile(Map.of("TEAM_REGISTRY", "http://reg")), "1000:1000", true,
                "NET", "REMOTE");

        assertThat(run).contains("TEAM_REGISTRY=http://reg", "MVN_MIRROR=http://mirror.internal:8080/maven",
                "QUVI_REMOTE_URL=http://10.0.0.5:8032", "QUVI_REMOTE_TOKEN=REMOTE", "GOPROXY=http://mirror.internal:8080/go");
        assertThat(run.get(run.size() - 1)).as("the image stays the orchestrator's").isEqualTo("orch:1");
        assertThat(shellNames(run)).as("and is told which of them are its shell's").containsExactlyInAnyOrder("TEAM_REGISTRY", "MVN_MIRROR",
                "QUVI_REMOTE_URL", "QUVI_REMOTE_TOKEN", "GOPROXY", "GONOSUMDB", "npm_config_registry", "PIP_INDEX_URL", "PIP_TRUSTED_HOST");
    }

    @Test
    void aProfileNeverTurnsTheOrchestratorAwayFromItsProviderItsAccountOrItsOwnProgram() {
        List<String> run = ContainerArgs.run("n", "c1", WITH_DOORS, profile(Map.of("PATH", "/opt/jdk/bin", "https_proxy", "http://else",
                "ANTHROPIC_BASE_URL", "http://else", "CLAUDE_CONFIG_DIR", "/x", "OPENAI_API_KEY", "k", "NODE_OPTIONS", "-r x")), "1000:1000", true,
                "", "");

        assertThat(run).noneMatch(a -> a.contains("http://else") || a.startsWith("PATH=") || a.startsWith("CLAUDE_")
                || a.startsWith("OPENAI_") || a.startsWith("NODE_OPTIONS"));
        assertThat(run).contains("https_proxy=http://proxy.internal:3128");
    }

    @Test
    void theNetworkThroughThePcIsHandedToTheImagesOwnProxy_andTheProxyVariablesStayTheProvidersWithoutIt() {
        List<String> run = ContainerArgs.run("n", "c1", WITH_DOORS, SandboxEnvironment.standard(WITH_DOORS), "1000:1000", true, "NET", "REMOTE");

        String direct = "localhost,127.0.0.1,10.0.0.5,mirror.internal,github.example";
        assertThat(run).contains("QUVI_NET_RELAY_URL=ws://10.0.0.5:8031", "QUVI_NET_TOKEN=NET", "QUVI_NET_DIRECT=" + direct,
                "QUVI_NET_UPSTREAM=http://proxy.internal:3128", "NO_PROXY=" + direct, "HTTPS_PROXY=http://proxy.internal:3128");
        assertThat(shellNames(run)).as("the door's token is the proxy's, not the shell's").doesNotContain("QUVI_NET_TOKEN");
        assertThat(ContainerArgs.run("n", "c1", WITH_DOORS, SandboxEnvironment.standard(WITH_DOORS), "1000:1000", true, "", ""))
                .as("without the door the image's proxy still knows the provider's, so the rest is not held there")
                .contains("QUVI_NET_UPSTREAM=http://proxy.internal:3128", "QUVI_NET_DIRECT=" + direct)
                .noneMatch(a -> a.startsWith("QUVI_NET_RELAY_URL") || a.startsWith("QUVI_NET_TOKEN") || a.startsWith("QUVI_REMOTE"));
    }

    @Test
    void aProfileChangedWhileTheSessionIsOpenReplacesTheContainerOnlyWhenTheSessionIsOpenedAgain() throws Exception {
        java.util.concurrent.atomic.AtomicReference<SandboxProfile> chosen = new java.util.concurrent.atomic.AtomicReference<>();
        ContainerExecutor e = new ContainerExecutor(files, docker, volumes, withDocker(OWN, fake.toString()),
                id -> java.util.Optional.ofNullable(chosen.get()), new InMemorySandboxRecords(), new AgentInstance("a", "b"), clock);
        assertThat(e.orchestratorEnvironment("c1")).as("no orchestrator of its own here").isEmpty();
        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(Files.createDirectories(dir.resolve("account")))).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));
        String opened = e.orchestratorEnvironment("c1");

        chosen.set(new SandboxProfile("p1", "java", "", "jvm:1", Map.of("TEAM_REGISTRY", "http://reg"), Map.of()));

        assertThat(e.orchestratorEnvironment("c1")).as("the caller sees it and opens the session again").isNotEqualTo(opened);
        long made = docker.count("run");
        e.ensureRunning("u1", "c1");
        assertThat(docker.count("run")).as("a shell call does not end the live session").isEqualTo(made);
        e.ensureRunning("u1", "c1", true);
        assertThat(docker.count("run")).isEqualTo(made + 1);
        channel.destroy();
    }

    /** The session opened on the old container is what keeps it: told apart, it is opened again once the work is over. */
    @Test
    void aSessionOpenedOnAnOldContainerForItsBackgroundWorkIsOpenedAgainOnceTheWorkIsOver() throws Exception {
        java.util.concurrent.atomic.AtomicReference<SandboxProfile> chosen = new java.util.concurrent.atomic.AtomicReference<>();
        ContainerExecutor e = new ContainerExecutor(files, docker, volumes, withDocker(OWN, fake.toString()),
                id -> java.util.Optional.ofNullable(chosen.get()), new InMemorySandboxRecords(), new AgentInstance("a", "b"), clock);
        Path account = Files.createDirectories(dir.resolve("account"));
        channelOn(e, account).destroy();
        long made = docker.count("run");
        chosen.set(new SandboxProfile("p1", "java", "", "jvm:1", Map.of("TEAM_REGISTRY", "http://reg"), Map.of()));

        docker.background = true;
        channelOn(e, account).destroy();
        String opened = e.orchestratorEnvironment("c1");
        assertThat(docker.count("run")).as("the work goes on").isEqualTo(made);
        assertThat(e.orchestratorEnvironment("c1")).as("nothing to open again for yet").isEqualTo(opened);

        docker.background = false;
        assertThat(e.orchestratorEnvironment("c1")).isNotEqualTo(opened);
        channelOn(e, account).destroy();
        assertThat(docker.count("run")).isEqualTo(made + 1);
    }

    /** A container of the other kind cannot serve the call, so there the work does not hold it. */
    @Test
    void aContainerOfTheOtherKindIsReplacedThoughBackgroundWorkRunsInIt() throws Exception {
        ContainerExecutor e = executor(OWN);
        e.ensureRunning("u1", "c1");
        docker.background = true;

        e.ensureRunning("u1", "c1", true);

        assertThat(docker.containers.values().iterator().next().image()).isEqualTo("orch:1");
    }

    @Test
    void theStandardContainerHasNoProviderProxyAndDiffersInLayoutFromTheOwnToolsOne() {
        List<String> run = ContainerArgs.run("quvi-sbx-c1", "c1", OWN, "1000:1000");

        assertThat(run).noneMatch(a -> a.startsWith("HTTPS_PROXY="));
        assertThat(ContainerArgs.layoutOfOwn(OWN)).isNotEqualTo(ContainerArgs.layoutOf(OWN));
    }

    @Test
    void anOwnToolsContainerNeedsTheImageAndTheWayToTheProvider() throws Exception {
        SandboxSettings noProxy = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), false, "wall", "",
                "orch:1", "");

        assertThat(OWN.ownToolsReady()).isTrue();
        assertThat(noProxy.ownToolsReady()).isFalse();
        assertThat(executor(noProxy).orchestratorLauncher("u1", "c1", new Home(dir))).isEmpty();
        assertThatThrownBy(() -> executor(noProxy).ensureRunning("u1", "c1", true))
                .isInstanceOf(SandboxUnavailableException.class);
    }

    @Test
    void aContainerMadeForTheOrchestratorStaysThatKindWhenAShellCallComes() throws Exception {
        ContainerExecutor e = executor(OWN);

        e.ensureRunning("u1", "c1", true);
        e.ensureRunning("u1", "c1");

        assertThat(docker.count("run")).isEqualTo(1);
        FakeDocker.Box box = docker.containers.values().iterator().next();
        assertThat(box.labels()).containsEntry(ContainerArgs.LABEL_KIND, "own");
        assertThat(box.image()).isEqualTo("orch:1");
    }

    @Test
    void theLoginFilesGoInBeforeTheChannelOpensAndOnlyTheNamesTheOrchestratorTakesComeBackWhenItCloses() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        Files.writeString(account.resolve(".credentials.json"), "{\"token\":\"old\"}");
        Files.writeString(account.resolve("settings.json"), "{\"theme\":\"x\"}");
        Files.createDirectories(account.resolve("projects/p"));
        Files.writeString(account.resolve("projects/p/rec1.jsonl"), "one\n");
        Files.writeString(account.resolve("projects/p/other-conversation.jsonl"), "someone else's\n");
        ContainerExecutor e = executor(withDocker(OWN, fake.toString()));

        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));
        assertThat(volumes.files).containsKeys(".orchestrator/claude/.credentials.json",
                ".orchestrator/claude/settings.json", ".orchestrator/claude/projects/p/rec1.jsonl");
        assertThat(volumes.files).doesNotContainKey(".orchestrator/claude/projects/p/other-conversation.jsonl");

        // inside, the orchestrator refreshes its login and the record grows; the model's code also writes a file the home does not take
        volumes.containerWrites(".orchestrator/claude/.credentials.json", "{\"token\":\"new\"}");
        volumes.containerWrites(".orchestrator/claude/projects/p/rec1.jsonl", "one\ntwo\n");
        volumes.containerWrites(".orchestrator/claude/planted.sh", "evil");
        volumes.containerWrites(".orchestrator/claude/settings.json", "{\"theme\":\"changed\"}");
        channel.destroy();

        assertThat(Files.readString(account.resolve(".credentials.json"))).isEqualTo("{\"token\":\"new\"}");
        assertThat(Files.readString(account.resolve("projects/p/rec1.jsonl"))).isEqualTo("one\ntwo\n");
        assertThat(Files.readString(account.resolve("settings.json"))).isEqualTo("{\"theme\":\"x\"}");
        assertThat(account.resolve("planted.sh")).doesNotExist();
    }

    private SessionProcess channelOn(ContainerExecutor e, Path account) throws IOException {
        return e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));
    }

    /** The account each opening named, and whether it knew the one before to be another. */
    private List<List<String>> accountsNamed() {
        return docker.calls.stream().filter(c -> c.contains(ContainerArgs.END_KEEPER_SCRIPT))
                .map(c -> c.subList(c.size() - 2, c.size())).toList();
    }

    /** What outlives the channel runs on the account it was started with, whatever the next channel brings. */
    @Test
    void whatOutlivedTheChannelIsEndedBeforeTheConversationOpensOnAnotherAccount() throws Exception {
        Path first = Files.createDirectories(dir.resolve("first"));
        Path second = Files.createDirectories(dir.resolve("second"));
        Files.writeString(second.resolve(".credentials.json"), "{\"token\":\"second\"}");
        ContainerExecutor e = executor(withDocker(OWN, fake.toString()));
        channelOn(e, first).destroy();
        channelOn(e, first).destroy();
        assertThat(accountsNamed()).hasSize(2).as("the same account").allMatch(a -> a.equals(accountsNamed().get(0)) && a.get(1).isEmpty());

        docker.nextRunExec = new DockerResult(1, "", 0, false);
        assertThatThrownBy(() -> channelOn(e, second)).isInstanceOf(SandboxUnavailableException.class);
        assertThat(volumes.files).as("no login goes in beside it").doesNotContainKey(".orchestrator/claude/.credentials.json");

        docker.nextRunExec = new DockerResult(0, "", 0, false);
        channelOn(e, second).destroy();
        assertThat(accountsNamed().subList(2, 4)).as("one that could not be ended is tried again")
                .allMatch(a -> !a.get(0).equals(accountsNamed().get(0).get(0)) && a.get(1).equals("known"));
        assertThat(volumes.files).containsKey(".orchestrator/claude/.credentials.json");
        // Another instance, which never opened this conversation, asks the container all the same.
        channelOn(executor(withDocker(OWN, fake.toString())), second).destroy();
        assertThat(accountsNamed()).hasSize(5);
        assertThat(accountsNamed().get(4)).isEqualTo(List.of(accountsNamed().get(3).get(0), ""));
    }

    private static int endKeeper(Path keeper, Path mark, String account, boolean known) throws Exception {
        List<String> end = ContainerArgs.endKeeper("box", keeper.toString(), mark.toString(), account, known);
        return new ProcessBuilder(end.subList(2, end.size())).start().waitFor();
    }

    private static Process keeperStarted(Path keeper, Path ready) throws Exception {
        Files.deleteIfExists(ready);
        Process kept = new ProcessBuilder("bash", keeper.toString()).start();
        for (int i = 0; i < 100 && !Files.exists(ready); i++) {
            Thread.sleep(50);
        }
        return kept;
    }

    /** Which account it runs on is read where it runs: the instance that opens the conversation may never have seen it. */
    @Test
    void whatOutlivedTheChannelIsJudgedByTheAccountWrittenBesideIt() throws Exception {
        Path keeper = dir.resolve("keeper.js");
        Path ready = dir.resolve("ready");
        Path mark = dir.resolve(".orchestrator/account");
        Files.writeString(keeper, "touch " + ready + "\nwhile :; do sleep 0.1; done\n");
        Process kept = keeperStarted(keeper, ready);
        try {
            assertThat(endKeeper(keeper, mark, "/first", false)).isZero();
            assertThat(kept.isAlive()).as("one of no known account goes on").isTrue();
            assertThat(mark).as("and nothing is claimed of it").doesNotExist();
            assertThat(endKeeper(keeper, mark, "/first", true)).isZero();
            assertThat(kept.waitFor()).isNotZero();

            kept = keeperStarted(keeper, ready);
            assertThat(endKeeper(keeper, mark, "/first", false)).isZero();
            assertThat(kept.isAlive()).as("the same account attaches to it again").isTrue();
            assertThat(Files.readString(mark)).doesNotContain("first");
            assertThat(endKeeper(keeper, mark, "/second", false)).isZero();
            assertThat(kept.waitFor()).as("ended by one that never opened the conversation").isNotZero();
            kept = keeperStarted(keeper, ready);
            assertThat(endKeeper(keeper, mark, "/second", true)).isZero();
            assertThat(kept.isAlive()).as("another instance had already brought it to this account").isTrue();
        } finally {
            kept.destroyForcibly();
        }
    }

    @Test
    void endingWhatOutlivedTheChannelWaitsForItToLeaveAndTouchesNothingElse() throws Exception {
        Path keeper = dir.resolve("keeper.js");
        Path said = dir.resolve("said");
        Path ready = dir.resolve("ready");
        Files.writeString(keeper, "trap 'sleep 0.5; echo left >> " + said + "; exit 0' TERM\ntouch " + ready
                + "\nwhile :; do sleep 0.1; done\n");
        Process kept = new ProcessBuilder("bash", keeper.toString()).start();
        Process other = new ProcessBuilder("sleep", "60").start();
        try {
            for (int i = 0; i < 100 && !Files.exists(ready); i++) {
                Thread.sleep(50);
            }
            Path mark = dir.resolve(".orchestrator/account");
            assertThat(endKeeper(keeper, mark, "/account", true)).isZero();
            assertThat(Files.readString(said)).as("told once, and waited for").isEqualTo("left\n");
            assertThat(other.isAlive()).isTrue();
            assertThat(endKeeper(keeper, mark, "/other", false)).as("nothing is there").isZero();
        } finally {
            kept.destroyForcibly();
            other.destroyForcibly();
        }
    }

    @Test
    void aRecordGrownPastTheLimitLeavesNoOlderCopyToGoOnWith() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        Path record = Files.createDirectories(account.resolve("projects/p")).resolve("rec1.jsonl");
        Files.writeString(record, "one\n");
        ContainerExecutor e = executor(withDocker(OWN, fake.toString()));
        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));

        volumes.containerWrites(".orchestrator/claude/projects/p/rec1.jsonl", "x".repeat(8 * 1024 * 1024 + 1));
        e.syncOrchestrator("u1", "c1");

        assertThat(record).doesNotExist();
        channel.destroy();
    }

    @Test
    void theTurnsFilesAndLoginComeBackWithoutClosingTheChannel() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        Files.writeString(account.resolve(".credentials.json"), "{\"token\":\"old\"}");
        ContainerExecutor e = executor(withDocker(OWN, fake.toString()));

        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));
        volumes.containerWrites("outputs/report.txt", "the result");
        volumes.containerWrites(".orchestrator/claude/.credentials.json", "{\"token\":\"refreshed\"}");

        e.syncOrchestrator("u1", "c1");

        assertThat(files.list("u1", "c1")).extracting(f -> f.name()).contains("outputs/report.txt");
        assertThat(Files.readString(account.resolve(".credentials.json"))).isEqualTo("{\"token\":\"refreshed\"}");
        channel.destroy();
    }

    @Test
    void whatTheContainersOwnUserWroteInTheLoginDirectoryIsFoundByTheRealListing() throws Exception {
        assumeTrue(!"root".equals(System.getProperty("user.name")), "the list of a carry shows root's files anywhere");
        Path box = dir.resolve("box");
        Files.createDirectories(box.resolve("outputs"));
        Path account = Files.createDirectories(dir.resolve("account"));
        Files.writeString(account.resolve(".credentials.json"), "{\"token\":\"old\"}");
        VolumeFiles real = new DockerVolumeFiles(new LocalDocker(box), OWN);
        ContainerExecutor e = new ContainerExecutor(files, docker, real, withDocker(OWN, fake.toString()),
                new InMemorySandboxRecords(), new AgentInstance("a", "b"), clock);

        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));
        Path login = box.resolve(".orchestrator/claude");
        Files.writeString(login.resolve(".credentials.json"), "{\"token\":\"refreshed\"}");
        Files.createDirectories(login.resolve("projects/p"));
        Files.writeString(login.resolve("projects/p/rec1.jsonl"), "one\n");
        Files.writeString(login.resolve("planted.sh"), "evil");
        e.syncOrchestrator("u1", "c1");

        assertThat(account.resolve(".credentials.json")).hasContent("{\"token\":\"refreshed\"}");
        assertThat(account.resolve("projects/p/rec1.jsonl")).hasContent("one\n");
        assertThat(account.resolve("planted.sh")).doesNotExist();
        assertThat(real.list("box").files().keySet()).as("a command's carry does not walk it")
                .noneMatch(n -> n.startsWith(".orchestrator/"));

        Files.writeString(login.resolve(".credentials.json"), "{\"token\":\"refreshed again\"}");
        channel.destroy();

        assertThat(account.resolve(".credentials.json")).hasContent("{\"token\":\"refreshed again\"}");
    }

    @Test
    void aLoginThisContainerDidNotTouchDoesNotReplaceTheOneAnotherConversationRefreshed() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        Files.writeString(account.resolve(".credentials.json"), "{\"token\":\"old\"}");
        ContainerExecutor e = executor(withDocker(OWN, fake.toString()));
        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));

        Files.writeString(account.resolve(".credentials.json"), "{\"token\":\"from another\"}");
        e.syncOrchestrator("u1", "c1");
        assertThat(account.resolve(".credentials.json")).hasContent("{\"token\":\"from another\"}");

        volumes.containerWrites(".orchestrator/claude/.credentials.json", "{\"token\":\"refreshed here\"}");
        e.syncOrchestrator("u1", "c1");
        assertThat(account.resolve(".credentials.json")).hasContent("{\"token\":\"refreshed here\"}");

        Files.writeString(account.resolve(".credentials.json"), "{\"token\":\"from another again\"}");
        channel.destroy();
        assertThat(account.resolve(".credentials.json")).hasContent("{\"token\":\"from another again\"}");
    }

    // incident 2026-12-28 — what did not come out was noted in a list nobody read (#12739).
    @Test
    void aFileOverTheLimitIsNamedToTheCallerForAsLongAsItStaysThere() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        Files.writeString(account.resolve(".credentials.json"), "{}");
        ContainerExecutor e = executor(withDocker(OWN, fake.toString()));
        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));
        volumes.containerWrites("outputs/big.bin", "x".repeat((1 << 20) + 1));

        List<NotBrought> first = e.syncOrchestrator("u1", "c1");
        List<NotBrought> second = e.syncOrchestrator("u1", "c1");

        assertThat(first).singleElement().satisfies(f -> {
            assertThat(f.name()).isEqualTo("outputs/big.bin");
            assertThat(f.reason()).isEqualTo(NotBrought.Reason.TOO_LARGE);
        });
        assertThat(second).as("the same file reads as the same").isEqualTo(first);
        channel.destroy();
    }

    @Test
    void aFileUploadedAfterTheChannelOpenedGoesIntoTheContainerBeforeTheNextTurn() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        Files.writeString(account.resolve(".credentials.json"), "{}");
        ContainerExecutor e = executor(withDocker(OWN, fake.toString()));
        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));
        files.put("u1", "c1", "later.csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));

        e.prepareOrchestrator("u1", "c1");

        assertThat(volumes.files).containsKey("later.csv");
        channel.destroy();
    }

    private void lastUsedDaysAgo(int days) throws IOException {
        Files.setLastModifiedTime(files.directory("u1", "c1").resolve(".touched"),
                FileTime.from(Instant.now().minus(days, ChronoUnit.DAYS)));
    }

    @Test
    void aTurnOfAnOrchestratorInTheContainerCountsAsAUseOfTheFilesThoughNothingIsCarried() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        Files.writeString(account.resolve(".credentials.json"), "{}");
        ContainerExecutor e = executor(withDocker(OWN, fake.toString()));
        files.put("u1", "c1", "data.csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));
        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));

        lastUsedDaysAgo(8);
        e.prepareOrchestrator("u1", "c1");
        files.sweepExpired();
        assertThat(files.list("u1", "c1")).as("the turn begins").hasSize(1);

        lastUsedDaysAgo(8);
        e.syncOrchestrator("u1", "c1");
        files.sweepExpired();
        assertThat(files.list("u1", "c1")).as("the turn ends").hasSize(1);
        channel.destroy();
    }

    @Test
    void aSyncForAConversationWithNoOrchestratorContainerDoesNothing() {
        executor(OWN).syncOrchestrator("u1", "never-opened");

        assertThat(docker.calls).isEmpty();
    }

    @Test
    void aLoginFileThatIsNotJsonNeverReplacesTheAccountsOwn() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        Files.writeString(account.resolve(".credentials.json"), "{\"token\":\"old\"}");
        ContainerExecutor e = executor(withDocker(OWN, fake.toString()));

        SessionProcess channel = e.orchestratorLauncher("u1", "c1", new Home(account)).orElseThrow()
                .start(new ProcessSpec(List.of("sidecar"), Map.of(), null));
        volumes.containerWrites(".orchestrator/claude/.credentials.json", "not json at all");
        channel.destroy();

        assertThat(Files.readString(account.resolve(".credentials.json"), StandardCharsets.UTF_8))
                .isEqualTo("{\"token\":\"old\"}");
    }

    @Test
    void anOrchestratorDirectoryOutsideTheOrchestratorAreaIsRefused() {
        OrchestratorHome elsewhere = new Home(dir) {
            @Override
            public String containerDir() {
                return "/work/outputs";
            }
        };

        assertThatThrownBy(() -> executor(OWN).orchestratorLauncher("u1", "c1", elsewhere))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
