package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.shell.ShellLimits;

/**
 * invariant — one container and one volume per session: made at the first call, reused after, started again after an
 * idle stop, replaced (volume kept) when its image is old and no background work runs in it, and removed with its
 * volume when the session goes; a
 * session's container that lives on another instance's docker is never used or removed from here. A replaced container
 * loses nothing the old one had written under outputs/ and not yet brought out. A command that only reads the
 * conversation's files counts as their use. A docker lost while a command runs is a sandbox that is not available, never
 * the command's own result.
 *
 * Rule: SBX-I2, SBX-I5, SBX-I6, SBX-I9, SBX-I12, SBX-I13, SBX-I19, CFL-I6
 */
class ContainerExecutorTest {

    private static final ShellLimits LIMITS = new ShellLimits(1000, 1_000_000, 1_000_000, Duration.ofSeconds(20), 1_000_000, 10);

    @TempDir
    Path root;

    FakeDocker docker = new FakeDocker();
    FakeVolumeFiles volumes = new FakeVolumeFiles();
    InMemorySandboxRecords records = new InMemorySandboxRecords();
    TestClock clock = new TestClock(Instant.parse("2026-12-15T00:00:00Z"));
    SessionWorkspaceService files;

    @BeforeEach
    void setUp() {
        files = SessionWorkspaceService.at(root, 1 << 20, 7);
    }

    private SandboxSettings settings(String image, boolean shared) {
        return new SandboxSettings(SandboxTier.TIER_1, "docker", image, "1g", "1", 256, "64m", Duration.ofHours(2),
                Duration.ofDays(7), "1000:1000", DockerConnection.local(), shared);
    }

    private ContainerExecutor executor(String instance, String image, boolean shared) {
        return new ContainerExecutor(files, docker, volumes, settings(image, shared), records,
                new AgentInstance(instance, "b-" + instance), clock);
    }

    private ExecResult run(ContainerExecutor e, String session, String script) throws Exception {
        return e.run(new ExecRequest("u1", session, script, LIMITS));
    }

    @Test
    void aCommandRunsForTheLimitItIsGivenAndATimeoutSaysSoAtExit124() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        ShellLimits long45 = new ShellLimits(1000, 1_000_000, 1_000_000, Duration.ofSeconds(45), 1_000_000, 10);
        docker.nextExec = new DockerResult(137, "partial\n", 8, true);

        ExecResult r = e.run(new ExecRequest("u1", "c1", "sleep 99", long45));

        assertThat(docker.execs.get(docker.execs.size() - 1).args()).containsSequence("timeout", "-k", "2", "45", "bash");
        assertThat(r.exitCode()).isEqualTo(124);
        assertThat(r.output()).endsWith("bash: timed out after 45 seconds\n");
    }

    @Test
    void anUnlimitedCommandHasNoTimeoutAndAStoppedOneIsKilledInsideTheContainer() {
        ContainerExecutor e = executor("a", "img:1", false);
        ShellLimits unlimited = new ShellLimits(1000, 1_000_000, 1_000_000, Duration.ZERO, 1_000_000, 10);
        docker.interruptExec = true;
        boolean interrupted;
        try {
            assertThatThrownBy(() -> e.run(new ExecRequest("u1", "c1", "sleep 99", unlimited)))
                    .isInstanceOf(SandboxUnavailableException.class);
        } finally {
            interrupted = Thread.interrupted();
        }

        assertThat(interrupted).as("the stop stays visible to the caller").isTrue();
        List<String> exec = docker.execs.get(0).args();
        assertThat(exec).doesNotContain("timeout");
        String marker = exec.get(exec.indexOf("-e") + 1);
        assertThat(docker.calls.get(docker.calls.size() - 1)).startsWith("exec")
                .contains(ContainerArgs.KILL_SCRIPT).endsWith(marker);
    }

    @Test
    void theFirstCallMakesOneContainerAndOneVolumeAndTheNextReusesThem() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);

        run(e, "c1", "ls");
        run(e, "c1", "ls");

        assertThat(docker.containers).hasSize(1);
        assertThat(docker.volumes).hasSize(1);
        assertThat(docker.count("run")).isEqualTo(1);
        // the volume is a named docker volume that points at no host path; the workspace files go in as a stream
        assertThat(docker.volumes.values()).containsExactly("");
        assertThat(docker.calls).allSatisfy(c -> assertThat(String.join(" ", c)).doesNotContain(files.root().toString()));
        assertThat(volumes.calls).contains("put");
        assertThat(records.find("c1")).get().satisfies(r -> {
            assertThat(r.instanceId()).isEqualTo("a");
            assertThat(r.state()).isEqualTo(SandboxRecord.State.RUNNING);
        });
    }

    @Test
    void twoSessionsGetTwoContainersAndTwoVolumes() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);

        run(e, "c1", "ls");
        run(e, "c2", "ls");

        assertThat(docker.containers).hasSize(2);
        assertThat(docker.volumes).hasSize(2);
    }

    @Test
    void theScriptGoesInOnStdinAndTheOutputComesBack() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        docker.nextExec = new DockerResult(3, "hello\n", 6, false);

        ExecResult result = run(e, "c1", "echo hello; exit 3");

        assertThat(result.output()).isEqualTo("hello\n");
        assertThat(result.exitCode()).isEqualTo(3);
        assertThat(docker.execs.get(0).stdin()).isEqualTo("echo hello; exit 3");
        assertThat(String.join(" ", docker.execs.get(0).args())).doesNotContain("echo hello");
    }

    @Test
    void aFileOfTheContainerIsReadWholeOrNotAtAll() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        docker.nextStreamOut = "3\na\nb".getBytes(StandardCharsets.UTF_8);
        assertThat(e.readFile("u1", "c1", "tmp/a.png", 10)).get()
                .satisfies(f -> assertThat(f.bytes()).isEqualTo("a\nb".getBytes(StandardCharsets.UTF_8)));

        docker.nextStreamOut = "11\n".getBytes(StandardCharsets.UTF_8);
        assertThat(e.readFile("u1", "c1", "tmp/a.png", 10)).get().satisfies(f -> {
            assertThat(f.size()).isEqualTo(11);
            assertThat(f.bytes()).isNull();
        });

        docker.nextStreamOut = new byte[0];
        docker.nextStream = new DockerResult(ContainerArgs.NO_FILE, "", 0, false);
        assertThat(e.readFile("u1", "c1", "none.png", 10)).isEmpty();

        docker.nextStream = new DockerResult(1, "Error response from daemon", 0, false);
        assertThatThrownBy(() -> e.readFile("u1", "c1", "a.png", 10)).isInstanceOf(SandboxUnavailableException.class);
    }

    /** The command itself, run by this machine's sh: a name that looks like an option, one with quotes, a folder, the cap. */
    @Test
    void theReadCommandTakesAnyNameAsAName(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("-n it's $x.png"), "abc");
        Files.createDirectory(dir.resolve("d"));

        assertThat(read(dir, "-n it's $x.png", 3)).isEqualTo("0:3\nabc");
        assertThat(read(dir, "-n it's $x.png", 2)).isEqualTo("0:3\n");
        assertThat(read(dir, "d", 3)).isEqualTo(ContainerArgs.NO_FILE + ":");
        assertThat(read(dir, "none", 3)).isEqualTo(ContainerArgs.NO_FILE + ":");
    }

    private static String read(Path dir, String name, long max) throws Exception {
        List<String> args = ContainerArgs.execRead("box", name, max);
        Process p = new ProcessBuilder(args.subList(args.indexOf("box") + 1, args.size())).directory(dir.toFile()).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return p.waitFor() + ":" + out;
    }

    @Test
    void anOutputPastTheLimitIsCutAndSaysSo() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        docker.nextExec = new DockerResult(0, "x".repeat(1000), 5000, false);

        ExecResult result = run(e, "c1", "yes");

        assertThat(result.truncated()).isTrue();
        assertThat(result.outputChars()).isEqualTo(5000);
        assertThat(result.output()).contains("[output cut at 1000 of 5000 characters");
    }

    @Test
    void aTimeoutExitsWith124AndSaysSo() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        docker.nextExec = new DockerResult(124, "partial", 7, false);

        ExecResult result = run(e, "c1", "sleep 100");

        assertThat(result.exitCode()).isEqualTo(124);
        assertThat(result.output()).contains("partial").contains("timed out after 20 seconds");
    }

    @Test
    void anIdleContainerIsStoppedAndTheNextCallStartsItAgainWithoutRemakingIt() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");
        clock.advance(Duration.ofHours(3));

        assertThat(e.reap()).isEqualTo(1);

        assertThat(docker.containers.values().iterator().next().running()).isFalse();
        assertThat(records.find("c1")).get().extracting(SandboxRecord::state).isEqualTo(SandboxRecord.State.STOPPED);
        run(e, "c1", "ls");
        assertThat(docker.containers.values().iterator().next().running()).isTrue();
        assertThat(docker.count("run")).isEqualTo(1);
        assertThat(docker.volumes).hasSize(1);
    }

    @Test
    void aCallDuringTheIdleWindowKeepsTheContainerRunning() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");
        clock.advance(Duration.ofHours(1));
        run(e, "c1", "ls");
        clock.advance(Duration.ofHours(1));

        assertThat(e.reap()).isZero();
    }

    @Test
    void aStoppedContainerPastItsTtlIsRemovedWithItsVolume() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");
        clock.advance(Duration.ofHours(3));
        e.reap();
        clock.advance(Duration.ofDays(8));

        assertThat(e.reap()).isEqualTo(1);

        assertThat(docker.containers).isEmpty();
        assertThat(docker.volumes).isEmpty();
        assertThat(records.find("c1")).isEmpty();
    }

    @Test
    void anOldImageReplacesTheContainerAndKeepsTheVolume() throws Exception {
        run(executor("a", "img:1", false), "c1", "ls");
        String volume = docker.volumes.keySet().iterator().next();

        run(executor("a", "img:2", false), "c1", "ls");

        assertThat(docker.containers).hasSize(1);
        assertThat(docker.containers.values().iterator().next().image()).isEqualTo("img:2");
        assertThat(docker.volumes).containsOnlyKeys(volume);
        assertThat(docker.count("volume", "create")).isEqualTo(1);
        assertThat(docker.count("volume", "rm")).isZero();
    }

    @Test
    void anOldImageWaitsForTheBackgroundWorkAndIsReplacedAtTheFirstCallAfterIt() throws Exception {
        for (boolean shared : new boolean[]{false, true}) {
            String session = "c-" + shared;
            String name = ContainerArgs.name(session);
            run(executor("a", "img:1", shared), session, "server &");
            ContainerExecutor updated = executor("a", "img:2", shared);
            List<String> emptied = new ArrayList<>();
            updated.whenEmptied(emptied::add);

            docker.background = true;
            assertThat(run(updated, session, "ls").exitCode()).isZero();
            assertThat(docker.containers.get(name).image()).isEqualTo("img:1");
            assertThat(records.find(session)).get().extracting(SandboxRecord::image).isEqualTo("img:1");
            assertThat(emptied).isEmpty();

            docker.background = false;
            run(updated, session, "ls");
            assertThat(docker.containers.get(name).image()).isEqualTo("img:2");
            assertThat(emptied).containsExactly(session);
        }
    }

    @Test
    void aSandboxThatIsStartedAgainOrReplacedSaysThatWhatRanInItIsGone_andOneThatGoesOnSaysNothing() throws Exception {
        List<String> emptied = new ArrayList<>();
        ContainerExecutor old = executor("a", "img:1", false);
        old.whenEmptied(emptied::add);
        run(old, "c1", "ls");
        run(old, "c1", "ls");
        assertThat(emptied).as("the first container had nothing before it").isEmpty();

        old.stop(ContainerArgs.name("c1"));
        run(old, "c1", "ls");
        assertThat(emptied).containsExactly("c1");

        ContainerExecutor updated = executor("a", "img:2", false);
        updated.whenEmptied(id -> {
            emptied.add(id);
            throw new IllegalStateException("the listener failed");
        });
        assertThat(run(updated, "c1", "ls").exitCode()).as("the call goes on").isZero();
        assertThat(emptied).containsExactly("c1", "c1");
    }

    @Test
    void aContainerMadeForAnotherNetworkIsReplacedAndTheVolumeKept() throws Exception {
        ContainerExecutor without = executor("a", "img:1", false);
        run(without, "c1", "ls");
        String volume = docker.volumes.keySet().iterator().next();
        SandboxSettings named = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), false, "tools-only");

        run(new ContainerExecutor(files, docker, named, records, new AgentInstance("a", "b-a"), clock), "c1", "ls");

        assertThat(docker.containers).hasSize(1);
        assertThat(docker.containers.values().iterator().next().runArgs()).contains("tools-only");
        assertThat(docker.volumes).containsOnlyKeys(volume);
    }

    @Test
    void endingTheProcessesStopsTheContainerAndTheNextCallStartsItOverTheSameVolume() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");
        String name = docker.containers.keySet().iterator().next();

        e.endProcesses("c1");

        assertThat(docker.containers.get(name).running()).isFalse();
        assertThat(docker.volumes).containsKey(name);
        assertThat(records.find("c1")).get().extracting(SandboxRecord::state).isEqualTo(SandboxRecord.State.STOPPED);
        run(e, "c1", "ls");
        assertThat(docker.containers.get(name).running()).isTrue();
        assertThat(docker.count("run")).as("the same container and volume").isEqualTo(1);
    }

    /** incident — 2026-12-25, a test on a real docker: the host's name did not resolve and the running container was taken for gone. */
    @Test
    void aDockerThatIsNotReachedIsNotAContainerThatIsGone() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");
        String name = docker.containers.keySet().iterator().next();

        for (String said : List.of("error during connect: dial tcp: lookup sandbox on 127.0.0.11:53: no such host",
                "dial unix /var/run/docker.sock: connect: no such file or directory")) {
            docker.unreachable = said;
            assertThatThrownBy(() -> e.endProcesses("c1")).isInstanceOf(SandboxUnavailableException.class);
            assertThatThrownBy(() -> e.remove(name)).isInstanceOf(IOException.class);
        }

        assertThat(records.find("c1")).get().extracting(SandboxRecord::state).isEqualTo(SandboxRecord.State.RUNNING);
    }

    @Test
    void endingTheProcessesFailsWhereItCannotBeSaidAndAsksNothingOfDockerWhereThereIsNoContainer() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        docker.down = true;
        e.endProcesses("never-ran");
        assertThat(e.hasBackgroundWork("never-ran")).isFalse();
        docker.down = false;
        run(e, "c1", "ls");

        docker.down = true;
        assertThatThrownBy(() -> e.endProcesses("c1")).isInstanceOf(SandboxUnavailableException.class);
        assertThat(e.hasBackgroundWork("c1")).as("unknown is told, not hidden").isTrue();
        docker.down = false;
        assertThatThrownBy(() -> executor("b", "img:1", false).endProcesses("c1"))
                .isInstanceOf(SandboxUnavailableException.class).hasMessageContaining("another instance");
        assertThat(docker.containers.values()).allMatch(FakeDocker.Box::running);
    }

    /** One process of a made-up /proc. */
    private static void process(Path proc, String pid, String cmdline, String oomScore, String environ) throws Exception {
        Path dir = Files.createDirectories(proc.resolve(pid));
        Files.writeString(dir.resolve("cmdline"), cmdline);
        Files.writeString(dir.resolve("oom_score_adj"), oomScore + "\n");
        Files.writeString(dir.resolve("environ"), environ);
    }

    private static String backgroundIn(Path proc) throws Exception {
        Process p = new ProcessBuilder("bash", "-c", ContainerArgs.BACKGROUND_SCRIPT, "background", proc.toString(),
                proc.resolve("sidecars").toString()).start();
        String out = new String(p.getInputStream().readAllBytes()).trim();
        assertThat(p.waitFor()).isZero();
        return out;
    }

    @Test
    void whatACommandLeftRunningIsToldFromTheContainersOwnProcesses() throws Exception {
        Path idle = root.resolve("idle");
        process(idle, "1", "sleep\0infinity\0", "0", "HOME=/work\0");
        process(idle, "7", "node\0daemon.js\0", "0", "PATH=/bin\0QUVI_NET_UPSTREAM=x\0");
        process(idle, "9", "", "500", "QUVI_EXEC_ID=ended\0");
        assertThat(backgroundIn(idle)).as("a dead process not yet collected is no work").isEqualTo("none");

        String[][] left = {{"0", "HOME=/work\0QUVI_EXEC_ID=x1\0"}, {"500", "HOME=/work\0"}, {"0", "CODEX_CI=1\0"}};
        for (int i = 0; i < left.length; i++) {
            Path proc = root.resolve("left" + i);
            process(proc, "1", "sleep\0infinity\0", "0", "HOME=/work\0");
            process(proc, "42", "make\0all\0", left[i][0], left[i][1]);
            assertThat(backgroundIn(proc)).isEqualTo("found");
        }

        // a sub-agent has no process: the sidecar that runs it says so, and one that was killed says nothing any more
        Path note = Files.createDirectories(idle.resolve("sidecars")).resolve("c1.work");
        Files.writeString(note, "7\n");
        assertThat(backgroundIn(idle)).isEqualTo("found");
        Files.writeString(note, "8\n");
        assertThat(backgroundIn(idle)).as("its process is gone").isEqualTo("none");
        Files.writeString(note, "1\n");
        assertThat(backgroundIn(idle)).as("its pid is another process's now").isEqualTo("none");
    }

    private static String leftIn(Path dir, String id) throws Exception {
        Process p = new ProcessBuilder("bash", "-c", ContainerArgs.LEFT_SCRIPT, "left", dir.toString(),
                "QUVI_EXEC_ID=" + id, "20").start();
        String out = new String(p.getInputStream().readAllBytes());
        assertThat(p.waitFor()).isZero();
        return out;
    }

    private static void leaveIn(Path dir, String id, String script) throws Exception {
        ProcessBuilder b = new ProcessBuilder("bash", "-c", ContainerArgs.LEAVE_SCRIPT, "leave", dir.toString());
        b.environment().put("QUVI_EXEC_ID", id);
        Process p = b.start();
        try (var in = p.getOutputStream()) {
            in.write(script.getBytes());
        }
        assertThat(p.waitFor(10, TimeUnit.SECONDS)).as("it does not wait for the command").isTrue();
        assertThat(p.exitValue()).isZero();
    }

    private static void eventually(Path dir, String id, String state) throws Exception {
        for (int i = 0; i < 100 && !leftIn(dir, id).startsWith(state); i++) {
            Thread.sleep(100);
        }
        assertThat(leftIn(dir, id)).startsWith(state);
    }

    @Test
    void aLeftCommandOutlivesItsCallAndTellsItsExitCodeAndTheEndOfItsOutput_andAKilledOneIsGone() throws Exception {
        Path gate = root.resolve("gate");
        Path done = root.resolve("it's done");
        String id = "cmd-" + UUID.randomUUID();
        leaveIn(done, id, "echo 'a long line that is cut'; until [ -f '" + gate + "' ]; do sleep 0.1; done; echo last; exit 3");
        eventually(done, id, "running");
        Files.createFile(gate);
        eventually(done, id, "exited 3\n");
        assertThat(leftIn(done, id)).endsWith("last\n").doesNotContain("a long line");

        Path killed = root.resolve("killed");
        String other = "cmd-" + UUID.randomUUID();
        leaveIn(killed, other, "sleep 600");
        eventually(killed, other, "running");
        new ProcessBuilder("bash", "-c", ContainerArgs.KILL_SCRIPT, "kill", "QUVI_EXEC_ID=" + other).start().waitFor();
        eventually(killed, other, "gone");
    }

    @Test
    void aSandboxWithALeftCommandIsNotIdle() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        e.leave("u1", "c1", "cmd-1", "make all");
        assertThat(docker.execs.get(docker.execs.size() - 1).stdin()).isEqualTo("make all");
        clock.advance(Duration.ofHours(3));

        e.holdWhile("c1"::equals);
        assertThat(e.reap()).isZero();
        e.holdWhile(id -> false);
        assertThat(e.reap()).isEqualTo(1);
    }

    @Test
    void discardRemovesTheContainerTheVolumeAndTheRow() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");

        e.discard("u1", "c1");
        e.discard("u1", "c1");

        assertThat(docker.containers).isEmpty();
        assertThat(docker.volumes).isEmpty();
        assertThat(records.find("c1")).isEmpty();
    }

    @Test
    void aDiscardThatDockerCannotDoIsFinishedByTheNextSweep() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");
        docker.down = true;

        e.discard("u1", "c1");

        assertThat(records.find("c1")).get().extracting(SandboxRecord::state).isEqualTo(SandboxRecord.State.DISCARDING);
        docker.down = false;
        assertThat(e.reap()).isEqualTo(1);
        assertThat(docker.containers).isEmpty();
        assertThat(records.find("c1")).isEmpty();
    }

    @Test
    void anotherInstancesContainerIsNeitherUsedNorRemovedWhenDockerIsNotShared() throws Exception {
        run(executor("a", "img:1", false), "c1", "ls");
        ContainerExecutor b = executor("b", "img:1", false);

        assertThatThrownBy(() -> run(b, "c1", "ls")).isInstanceOf(SandboxUnavailableException.class)
                .hasMessageContaining("another instance");
        b.discard("u1", "c1");
        clock.advance(Duration.ofDays(30));

        assertThat(b.reap()).isZero();
        assertThat(docker.containers).hasSize(1);
        assertThat(records.find("c1")).isPresent();
    }

    @Test
    void anotherInstancesContainerIsUsedWhenDockerIsShared() throws Exception {
        run(executor("a", "img:1", true), "c1", "ls");

        run(executor("b", "img:1", true), "c1", "ls");

        assertThat(docker.count("run")).isEqualTo(1);
        assertThat(records.find("c1")).get().extracting(SandboxRecord::instanceId).isEqualTo("a");
    }

    @Test
    void aNameTakenByAnotherSessionIsRefused() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");
        // someone relabelled the container to another session
        String name = docker.containers.keySet().iterator().next();
        FakeDocker.Box box = docker.containers.get(name);
        box.labels().put(ContainerArgs.LABEL_SESSION, "someone-else");
        records.delete("c1");

        assertThatThrownBy(() -> run(e, "c1", "ls")).isInstanceOf(SandboxUnavailableException.class);
        assertThat(docker.containers).hasSize(1);
    }

    @Test
    void aDockerThatDoesNotAnswerIsAnErrorTheModelCanReadWithoutHostDetails() {
        docker.down = true;
        ContainerExecutor e = executor("a", "img:1", false);

        assertThatThrownBy(() -> run(e, "c1", "ls")).isInstanceOf(SandboxUnavailableException.class)
                .hasMessage("the sandbox is not available right now").hasMessageNotContaining("docker");
    }

    @Test
    void aDockerThatGoesAwayAfterTheContainerExistsIsTheSameError() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");
        volumes.down = true;
        files.write("u1", "c1", "outputs/new.txt", "x".getBytes());

        assertThatThrownBy(() -> run(e, "c1", "ls")).isInstanceOf(SandboxUnavailableException.class);
    }

    @Test
    void aDockerLostWhileACommandRunsIsTheSameErrorAndNotTheCommandsResult() {
        ContainerExecutor e = executor("a", "img:1", false);
        docker.lostWhileRunning = "error during connect: Get \"https://box.internal:2376/\": connection reset by peer";

        // a dropped stream can also look like a clean end, and a docker that stops answering runs into the outer limit
        for (DockerResult lost : List.of(new DockerResult(1, "half", 4, false), new DockerResult(255, "", 0, false),
                new DockerResult(0, "half", 4, false), new DockerResult(-1, "half", 4, true))) {
            docker.nextExec = lost;
            assertThatThrownBy(() -> run(e, "c1", "make")).as("%s", lost).isInstanceOf(SandboxUnavailableException.class)
                    .hasMessage("the sandbox is not available right now")
                    .satisfies(t -> assertThat(t.getCause().toString()).doesNotContain("box.internal"));
        }
    }

    @Test
    void theContainerRunsAsTheOwnerOfTheWorkspaceWhenNoUserIsSet() throws Exception {
        SandboxSettings auto = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "", DockerConnection.local(), false);
        new ContainerExecutor(files, docker, auto, records, new AgentInstance("a", "b"), clock).run(
                new ExecRequest("u1", "c1", "ls", LIMITS));

        Object uid = Files.getAttribute(files.directory("u1", "c1"), "unix:uid");
        Object gid = Files.getAttribute(files.directory("u1", "c1"), "unix:gid");
        assertThat(docker.containers.values().iterator().next().runArgs()).containsSubsequence("--user", uid + ":" + gid);
    }

    @Test
    void aFileTheToolsWroteGoesInBeforeTheCommandAndWhatTheCommandWroteComesBack() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        files.put("u1", "c1", "data.csv", "a,b\n1,2\n".getBytes());
        run(e, "c1", "ls");
        assertThat(volumes.files).containsKey("data.csv");

        volumes.containerWrites("outputs/result.txt", "done");
        ExecResult result = run(e, "c1", "ls");

        assertThat(Files.readString(files.resolve("u1", "c1", "outputs/result.txt").orElseThrow())).isEqualTo("done");
        assertThat(result.output()).doesNotContain("not brought out");
    }

    private void lastUsedDaysAgo(int days) throws IOException {
        Files.setLastModifiedTime(files.directory("u1", "c1").resolve(".touched"),
                FileTime.from(Instant.now().minus(days, ChronoUnit.DAYS)));
    }

    @Test
    void filesACommandOnlyReadsAreKept_andGoOnceNoCommandRunsForThePeriod() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        files.put("u1", "c1", "data.csv", "a,b\n1,2\n".getBytes());
        run(e, "c1", "cat data.csv");
        lastUsedDaysAgo(8);

        run(e, "c1", "cat data.csv");
        files.sweepExpired();
        assertThat(files.list("u1", "c1")).hasSize(1);

        lastUsedDaysAgo(8);
        files.sweepExpired();
        assertThat(files.list("u1", "c1")).isEmpty();
    }

    @Test
    void filesAreKeptWhileALeftCommandStillRuns() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        files.put("u1", "c1", "data.csv", "a,b\n1,2\n".getBytes());
        run(e, "c1", "ls");
        lastUsedDaysAgo(8);
        docker.nextRunExec = new DockerResult(0, "running\n", 8, false);

        assertThat(e.left("u1", "c1", "w1").state()).isEqualTo(LeftCommand.State.RUNNING);
        files.sweepExpired();

        assertThat(files.list("u1", "c1")).hasSize(1);
    }

    private String local(String name) throws Exception {
        return Files.readString(files.resolve("u1", "c1", name).orElseThrow());
    }

    @Test
    void aReplacedContainerKeepsWhatTheOldOneWroteAndSendsWhatTheAgentChanged() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        files.write("u1", "c1", "outputs/report.csv", "old".getBytes());
        files.write("u1", "c1", "outputs/note.md", "old".getBytes());
        run(e, "c1", "ls");
        // a stopped command brings nothing out
        volumes.containerWrites("outputs/report.csv", "rewritten in the container");
        files.write("u1", "c1", "outputs/note.md", "changed by the agent".getBytes());
        docker.containers.clear();

        run(e, "c1", "ls");

        assertThat(docker.count("run")).isEqualTo(2);
        assertThat(local("outputs/report.csv")).isEqualTo("rewritten in the container");
        assertThat(local("outputs/note.md")).isEqualTo("changed by the agent");
        assertThat(new String(volumes.files.get("outputs/note.md"))).isEqualTo("changed by the agent");
    }

    @Test
    void aContainerReplacedAfterARestartKeepsWhatTheOldOneWrote_whetherACommandOrALeftOnesCheckComesFirst()
            throws Exception {
        for (boolean leftFirst : new boolean[] {false, true}) {
            files.write("u1", "c1", "outputs/report.csv", "old".getBytes());
            run(executor("a", "img:1", false), "c1", "ls");
            volumes.containerWrites("outputs/report.csv", "rewritten in the container");
            files.put("u1", "c1", "in" + leftFirst + ".csv", "a,b".getBytes());

            ContainerExecutor restarted = executor("a", "img:2", false);
            if (leftFirst) {
                restarted.left("u1", "c1", UUID.randomUUID().toString());
            }
            run(restarted, "c1", "ls");

            assertThat(local("outputs/report.csv")).isEqualTo("rewritten in the container");
            assertThat(new String(volumes.files.get("outputs/report.csv"))).isEqualTo("rewritten in the container");
            assertThat(volumes.files).as("what the volume lacks is sent").containsKey("in" + leftFirst + ".csv");
        }
    }

    @Test
    void aNewVolumeWhoseFirstFillFailedIsFilledAgainFromTheWorkspace() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        files.write("u1", "c1", "outputs/report.csv", "the whole report".getBytes());
        volumes.down = true;
        assertThatThrownBy(() -> run(e, "c1", "ls")).isInstanceOf(SandboxUnavailableException.class);
        volumes.down = false;
        volumes.containerWrites("outputs/report.csv", "the wh");

        run(e, "c1", "ls");

        assertThat(local("outputs/report.csv")).isEqualTo("the whole report");
        assertThat(new String(volumes.files.get("outputs/report.csv"))).isEqualTo("the whole report");
    }

    @Test
    void anOldBindVolumeIsReplacedByANamedVolumeAndTheContainerToo() throws Exception {
        ContainerExecutor e = executor("a", "img:1", false);
        run(e, "c1", "ls");
        // a volume and a container made by the host-path layout
        String name = docker.containers.keySet().iterator().next();
        FakeDocker.Box old = docker.containers.get(name);
        old.labels().put(ContainerArgs.LABEL_LAYOUT, "1");
        docker.volumes.put(name, "/srv/ws/u1/c1");

        run(e, "c1", "ls");

        assertThat(docker.volumes).containsEntry(name, "");
        assertThat(docker.containers.get(name).labels()).containsEntry(ContainerArgs.LABEL_LAYOUT, ContainerArgs.LAYOUT);
    }

    @Test
    void theInterpreterTierNeedsNoDockerAtAll() throws Exception {
        InterpreterExecutor interpreter = new InterpreterExecutor(files);

        ExecResult result = interpreter.run(new ExecRequest("u1", "c1", "echo hi", LIMITS));

        assertThat(result.output()).isEqualTo("hi\n");
        assertThat(interpreter.tier()).isEqualTo(SandboxTier.TIER_0);
        assertThat(interpreter.shell()).isEqualTo(Executor.SHELL_INTERPRETER);
        assertThat(interpreter.launcher("u1", "c1")).isEmpty();
        assertThat(docker.calls).isEmpty();
    }

    private ContainerExecutor profiled(Map<String, SandboxProfile> bySession, String mirror) {
        SandboxSettings s = new SandboxSettings(SandboxTier.TIER_1, "docker", "default:1", "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), false, "", mirror);
        return new ContainerExecutor(files, docker, volumes, s, id -> java.util.Optional.ofNullable(bySession.get(id)),
                records, new AgentInstance("a", "b-a"), clock);
    }

    private static SandboxProfile profile(String name, String image, Map<String, String> env, Map<String, String> mirrorEnv) {
        return new SandboxProfile("id-" + name, name, "", image, env, mirrorEnv);
    }

    @Test
    void conversationsOfDifferentProfilesGetContainersOfDifferentImagesAndOneWithNoProfileGetsTheDefault() throws Exception {
        Map<String, SandboxProfile> picks = new java.util.HashMap<>();
        picks.put("c-java", profile("java", "acme/java-box:1", Map.of(), Map.of()));
        picks.put("c-py", profile("py", "acme/py-box:2", Map.of(), Map.of()));
        ContainerExecutor e = profiled(picks, "");

        run(e, "c-java", "ls");
        run(e, "c-py", "ls");
        run(e, "c-none", "ls");

        assertThat(docker.containers.values()).extracting(FakeDocker.Box::image)
                .containsExactlyInAnyOrder("acme/java-box:1", "acme/py-box:2", "default:1");
        assertThat(records.find("c-java")).get().extracting(SandboxRecord::image).isEqualTo("acme/java-box:1");
        assertThat(records.find("c-none")).get().extracting(SandboxRecord::image).isEqualTo("default:1");
    }

    @Test
    void aProfileChangeOrAChoiceReplacesTheContainerAndKeepsTheVolume() throws Exception {
        Map<String, SandboxProfile> picks = new java.util.HashMap<>();
        ContainerExecutor e = profiled(picks, "");
        run(e, "c1", "ls");
        String name = ContainerArgs.name("c1");
        assertThat(docker.containers.get(name).image()).isEqualTo("default:1");

        picks.put("c1", profile("java", "acme/java-box:1", Map.of("JAVA_OPTS", "-Xmx512m"), Map.of()));
        run(e, "c1", "ls");
        assertThat(docker.containers.get(name).image()).isEqualTo("acme/java-box:1");

        run(e, "c1", "ls");
        assertThat(docker.count("run")).as("the same profile reuses the container").isEqualTo(2);

        // same image, another variable: still a different environment
        picks.put("c1", profile("java", "acme/java-box:1", Map.of("JAVA_OPTS", "-Xmx1g"), Map.of()));
        run(e, "c1", "ls");
        assertThat(docker.count("run")).isEqualTo(3);

        picks.remove("c1");
        run(e, "c1", "ls");
        assertThat(docker.containers.get(name).image()).isEqualTo("default:1");
        assertThat(docker.volumes).as("one volume the whole time").hasSize(1);
    }

    @Test
    void aProfilesMirrorEnvironmentReachesTheContainerOnlyWhereTheDeploymentNamesAMirror() throws Exception {
        Map<String, SandboxProfile> picks = new java.util.HashMap<>();
        picks.put("c1", profile("java", "acme/java-box:1", Map.of("TOOL_HOME", "/opt/tool"),
                Map.of("TOOL_MIRROR", "{mirror}/maven/", "TOOL_HOST", "{mirrorHost}")));

        run(profiled(picks, "http://mirror.internal:8080/"), "c1", "ls");
        FakeDocker.Box with = docker.containers.get(ContainerArgs.name("c1"));
        assertThat(with.runArgs()).containsSubsequence("-e", "TOOL_MIRROR=http://mirror.internal:8080/maven/");
        assertThat(with.runArgs()).containsSubsequence("-e", "TOOL_HOST=mirror.internal");
        assertThat(with.runArgs()).containsSubsequence("-e", "TOOL_HOME=/opt/tool");

        docker.containers.clear();
        run(profiled(picks, ""), "c1", "ls");
        FakeDocker.Box without = docker.containers.get(ContainerArgs.name("c1"));
        assertThat(without.runArgs()).containsSubsequence("-e", "TOOL_HOME=/opt/tool");
        assertThat(without.runArgs()).noneMatch(a -> a.startsWith("TOOL_MIRROR") || a.startsWith("TOOL_HOST"));
    }

    @Test
    void theRemoteServersAreToldWithACheckForTheCommandsOnlyWhereTheConversationPickedAProfile() {
        SandboxSettings door = new SandboxSettings(SandboxTier.TIER_1, "docker", "default:1", "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), false, "wall", "", "", "", "", "",
                "http://10.0.0.5:8032");
        Map<String, SandboxProfile> picks = Map.of("c-java", profile("java", "acme/java-box:1", Map.of(), Map.of()),
                "c-java-no-server", profile("java", "acme/java-box:1", Map.of(), Map.of()));
        ContainerExecutor e = new ContainerExecutor(files, docker, volumes, door, id -> java.util.Optional.ofNullable(picks.get(id)),
                records, new AgentInstance("a", "b-a"), clock);
        e.remoteDirsPrompt((owner, id) -> id.endsWith("no-server") ? null : "remote servers: web1");

        assertThat(e.remoteDirsPrompt("u1", "c-none")).isEqualTo("remote servers: web1");
        assertThat(e.remoteDirsPrompt("u1", "c-java")).startsWith("remote servers: web1")
                .contains("command -v secret", "cannot be used with this profile");
        assertThat(e.remoteDirsPrompt("u1", "c-java-no-server")).isNull();
    }
}
