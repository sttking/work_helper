package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.LeasesOf;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.shell.ShellLimits;

/**
 * invariant — a session's sandbox has one row in the shared database, and two instances read it: where docker is not
 * shared the instance that made the container keeps using, stopping and removing it and the other is refused; where docker
 * is shared either instance uses it and the sweep of either stops it once idle, but never while the other works in it.
 * A command left in it is said to be ended only when it no longer runs.
 *
 * Rule: SBX-I6
 */
@SpringBootTest
class SandboxTwoInstancesTest {

    private static final ShellLimits LIMITS = new ShellLimits(1000, 1_000_000, 1_000_000, Duration.ofSeconds(20), 1_000_000, 10);

    @Autowired
    private QuringSandboxRepository repository;

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;

    @TempDir
    Path root;

    private final TestClock clock = new TestClock(Instant.now());

    private ContainerExecutor executor(String instance, Docker docker, boolean shared) {
        return executor(instance, docker, shared, "img:1");
    }

    private ContainerExecutor executor(String instance, Docker docker, boolean shared, String image) {
        SandboxSettings settings = new SandboxSettings(SandboxTier.TIER_1, "docker", image, "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), shared);
        ContainerExecutor executor = new ContainerExecutor(SessionWorkspaceService.at(root, 1 << 20, 7), docker, settings,
                new DbSandboxRecords(repository, 90), new AgentInstance(instance, "boot-" + instance), clock);
        executor.leases(LeasesOf.instance(context, new AgentInstance(instance, "boot-" + instance)));
        return executor;
    }

    private static String id() {
        return "conv-" + UUID.randomUUID();
    }

    @Test
    void theOtherInstanceReadsTheRowAndIsRefusedWhereDockerIsNotShared() throws Exception {
        String c = id();
        FakeDocker dockerA = new FakeDocker();
        FakeDocker dockerB = new FakeDocker();
        ContainerExecutor a = executor("a-" + c, dockerA, false);
        ContainerExecutor b = executor("b-" + c, dockerB, false);

        a.run(new ExecRequest("u1", c, "ls", LIMITS));

        assertThat(repository.findById(c)).get().satisfies(row -> {
            assertThat(row.getInstanceId()).isEqualTo("a-" + c);
            assertThat(row.getState()).isEqualTo("RUNNING");
        });
        assertThatThrownBy(() -> b.run(new ExecRequest("u1", c, "ls", LIMITS))).isInstanceOf(SandboxUnavailableException.class)
                .hasMessageContaining("another instance");
        assertThat(dockerB.containers).isEmpty();
        assertThat(dockerB.calls).as("B asked its docker for nothing").isEmpty();

        clock.advance(Duration.ofHours(3));
        assertThat(b.reap()).isZero();
        assertThat(a.reap()).isEqualTo(1);
        assertThat(repository.findById(c)).get().extracting(r -> r.getState()).isEqualTo("STOPPED");
        assertThat(dockerA.containers.values().iterator().next().running()).isFalse();

        a.discard("u1", c);
        assertThat(repository.findById(c)).isEmpty();
        assertThat(dockerA.containers).isEmpty();
    }

    @Test
    void aLeftCommandIsSaidToBeEndedOnlyByTheInstanceThatHasTheSandbox_andOnlyWhenDockerAnswered() throws Exception {
        String c = id();
        FakeDocker dockerA = new FakeDocker();
        FakeDocker dockerB = new FakeDocker();
        ContainerExecutor a = executor("a-" + c, dockerA, false);
        ContainerExecutor b = executor("b-" + c, dockerB, false);
        a.leave("u1", c, "cmd-1", "make all");

        assertThat(b.endLeft(c, "cmd-1")).isFalse();
        assertThat(dockerB.calls).isEmpty();
        dockerA.unreachable = "Cannot connect to the Docker daemon";
        assertThat(a.endLeft(c, "cmd-1")).isFalse();
        dockerA.unreachable = "";
        assertThat(a.endLeft(c, "cmd-1")).isTrue();

        a.endProcesses(c);
        assertThat(b.endLeft(c, "cmd-1")).as("nothing runs in a stopped sandbox").isTrue();
    }

    @Test
    void whereDockerIsSharedEitherInstanceUsesAndSweepsTheSameContainer() throws Exception {
        String c = id();
        FakeDocker docker = new FakeDocker();
        ContainerExecutor a = executor("a-" + c, docker, true);
        ContainerExecutor b = executor("b-" + c, docker, true);

        a.run(new ExecRequest("u1", c, "ls", LIMITS));
        b.run(new ExecRequest("u1", c, "ls", LIMITS));

        assertThat(docker.count("run")).isEqualTo(1);
        clock.advance(Duration.ofHours(3));
        assertThat(b.reap()).isGreaterThanOrEqualTo(1);
        assertThat(docker.containers.values().iterator().next().running()).isFalse();
        b.discard("u1", c);
        assertThat(docker.containers).isEmpty();
    }

    @Test
    void theOtherInstancesSweepLeavesAContainerWhoseCommandOutlivesTheIdleLimit() throws Exception {
        String c = id();
        FakeDocker docker = new FakeDocker();
        Held held = new Held(docker, "exec");
        ContainerExecutor a = executor("a-" + c, held, true);
        ContainerExecutor b = executor("b-" + c, docker, true);
        CompletableFuture<ExecResult> command = running(a, c);
        assertThat(held.reached.await(20, TimeUnit.SECONDS)).isTrue();

        clock.advance(Duration.ofHours(3));
        a.keepBusy();
        b.reap();

        assertThat(only(docker).running()).isTrue();
        held.go.countDown();
        command.get(20, TimeUnit.SECONDS);
        a.keepBusy();
        clock.advance(Duration.ofHours(3));
        a.keepBusy();
        b.reap();
        assertThat(only(docker).running()).as("the command ended, so the idle limit counts again").isFalse();
    }

    @Test
    void aContainerInATurnOfTheOtherInstanceIsNeitherStoppedReplacedNorRemoved() throws Exception {
        String c = id();
        FakeDocker docker = new FakeDocker();
        executor("a-" + c, docker, true).run(new ExecRequest("u1", c, "ls", LIMITS));
        ContainerExecutor b = executor("b-" + c, docker, true, "img:2");
        turnOn("a-" + c, c);
        clock.advance(Duration.ofHours(3));

        b.reap();
        b.discard("u1", c);
        assertThatThrownBy(() -> b.endProcesses(c)).isInstanceOf(SandboxUnavailableException.class);
        b.run(new ExecRequest("u1", c, "ls", LIMITS));

        assertThat(only(docker).running()).isTrue();
        assertThat(only(docker).image()).isEqualTo("img:1");
        assertThat(docker.count("stop") + docker.count("rm")).isZero();

        jdbc.update("DELETE FROM quring_instance WHERE instance_id = ?", "a-" + c);
        b.run(new ExecRequest("u1", c, "ls", LIMITS));
        assertThat(only(docker).image()).as("its owner is gone, so the next call brings the new image").isEqualTo("img:2");
    }

    @Test
    void aDiscardWaitsOutAContainerTheOtherInstanceJustUsedAndTheSweepFinishesItOnceNothingUsesIt() throws Exception {
        String c = id();
        FakeDocker docker = new FakeDocker();
        ContainerExecutor a = executor("a-" + c, docker, true);
        ContainerExecutor b = executor("b-" + c, docker, true);
        a.run(new ExecRequest("u1", c, "ls", LIMITS));

        b.discard("u1", c);
        b.reap();
        assertThat(only(docker).running()).as("a turn that just began is not in the database yet").isTrue();

        turnOn("a-" + c, c);
        clock.advance(Duration.ofMinutes(5));
        b.reap();
        assertThat(only(docker).running()).isTrue();

        jdbc.update("UPDATE quring_workflow SET workflow_status = 'completed' WHERE session_id = ?", c);
        b.reap();
        assertThat(docker.containers).isEmpty();
        assertThat(repository.findById(c)).isEmpty();
    }

    @Test
    void aCallThatMeetsTheOtherInstancesIdleStopWaitsForItAndStartsTheContainerAgain() throws Exception {
        String c = id();
        FakeDocker docker = new FakeDocker();
        ContainerExecutor a = executor("a-" + c, docker, true);
        a.run(new ExecRequest("u1", c, "ls", LIMITS));
        clock.advance(Duration.ofHours(3));
        Held held = new Held(docker, "stop");
        ContainerExecutor b = executor("b-" + c, held, true);
        CompletableFuture<Integer> sweep = CompletableFuture.supplyAsync(b::reap);
        assertThat(held.reached.await(20, TimeUnit.SECONDS)).isTrue();

        int before = docker.execs.size();
        CompletableFuture<ExecResult> command = running(a, c);
        Thread.sleep(600);
        assertThat(docker.execs).as("nothing runs in a container that is being stopped").hasSize(before);
        held.go.countDown();
        sweep.get(20, TimeUnit.SECONDS);
        command.get(20, TimeUnit.SECONDS);

        assertThat(only(docker).running()).isTrue();
        assertThat(docker.count("start")).isEqualTo(1);
        assertThat(repository.findById(c)).get().extracting(QuringSandbox::getState).isEqualTo("RUNNING");
    }

    @Test
    void aDiscardPutOffForATurnIsNotFinishedByTheSweepOfTheInstanceThatRunsTheTurn() throws Exception {
        String c = id();
        FakeDocker docker = new FakeDocker();
        Held held = new Held(docker, "exec");
        ContainerExecutor a = executor("a-" + c, held, true);
        ContainerExecutor b = executor("b-" + c, docker, true);
        CompletableFuture<ExecResult> command = running(a, c);
        assertThat(held.reached.await(20, TimeUnit.SECONDS)).isTrue();
        b.discard("u1", c);
        clock.advance(Duration.ofMinutes(5));

        a.reap();
        assertThat(only(docker).running()).as("its command still runs").isTrue();

        turnOn("a-" + c, c);
        held.go.countDown();
        command.get(20, TimeUnit.SECONDS);
        clock.advance(Duration.ofMinutes(5));
        a.reap();
        assertThat(only(docker).running()).as("between two commands of its turn").isTrue();

        jdbc.update("UPDATE quring_workflow SET workflow_status = 'completed' WHERE session_id = ?", c);
        a.reap();
        assertThat(docker.containers).isEmpty();
    }

    @Test
    void aCommandAfterADiscardThatWasPutOffDoesNotCancelTheDiscard() throws Exception {
        String c = id();
        FakeDocker docker = new FakeDocker();
        ContainerExecutor a = executor("a-" + c, docker, true);
        ContainerExecutor b = executor("b-" + c, docker, true);
        a.run(new ExecRequest("u1", c, "ls", LIMITS));
        turnOn("a-" + c, c);
        b.discard("u1", c);

        a.run(new ExecRequest("u1", c, "ls", LIMITS));
        assertThat(repository.findById(c)).get().extracting(QuringSandbox::getState).isEqualTo("DISCARDING");

        jdbc.update("UPDATE quring_workflow SET workflow_status = 'completed' WHERE session_id = ?", c);
        clock.advance(Duration.ofMinutes(5));
        b.reap();
        assertThat(docker.containers).isEmpty();
        assertThat(repository.findById(c)).isEmpty();
    }

    private static CompletableFuture<ExecResult> running(ContainerExecutor executor, String session) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return executor.run(new ExecRequest("u1", session, "sleep", LIMITS));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static FakeDocker.Box only(FakeDocker docker) {
        assertThat(docker.containers).hasSize(1);
        return docker.containers.values().iterator().next();
    }

    private void turnOn(String instance, String session) {
        jdbc.update("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at) VALUES (?, ?, CURRENT_TIMESTAMP, "
                + "CURRENT_TIMESTAMP)", instance, "boot-" + instance);
        jdbc.update("INSERT INTO quring_workflow (workflow_id, session_id, workflow_seq, workflow_type, workflow_status, "
                + "workflow_start, owner_instance, owner_boot_id) VALUES (?, ?, 1, 'AGENT', 'running', CURRENT_TIMESTAMP, ?, ?)",
                "w-" + session, session, instance, "boot-" + instance);
    }

    /** 부른 명령 하나를 docker 에 가기 전에 붙잡아 둔다. */
    private static final class Held implements Docker {
        final CountDownLatch reached = new CountDownLatch(1);
        final CountDownLatch go = new CountDownLatch(1);
        private final FakeDocker inner;
        private final String verb;

        Held(FakeDocker inner, String verb) {
            this.inner = inner;
            this.verb = verb;
        }

        private void hold(String called) throws IOException {
            if (!verb.equals(called)) {
                return;
            }
            reached.countDown();
            try {
                go.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        }

        @Override
        public DockerResult run(List<String> args, Duration timeout) throws IOException {
            hold(args.get(0).equals("exec") ? "" : args.get(0));
            return inner.run(args, timeout);
        }

        @Override
        public DockerResult exec(List<String> args, String stdin, Duration timeout, int maxOutputChars) throws IOException {
            hold("exec");
            return inner.exec(args, stdin, timeout, maxOutputChars);
        }

        @Override
        public DockerResult stream(List<String> args, InputStream stdin, OutputStream stdout, Duration timeout) throws IOException {
            return inner.stream(args, stdin, stdout, timeout);
        }

        @Override
        public Map<String, String> clientEnv() {
            return inner.clientEnv();
        }
    }

    @Test
    void aStateOfANewerVersionIsReadAndIsNotOverwrittenByTheNextCommand() {
        String c = id();
        DbSandboxRecords records = new DbSandboxRecords(repository, 90);
        records.save(new SandboxRecord(c, "a-" + c, "box", "img:1", SandboxRecord.State.STOPPED, clock.instant(), clock.instant()));
        jdbc.update("UPDATE quring_sandbox SET state = 'LATER' WHERE session_id = ?", c);

        assertThat(records.find(c).orElseThrow().state()).isEqualTo(SandboxRecord.State.UNREAD);
        assertThat(records.running(c, "box", "img:1", clock.instant())).isTrue();
        assertThat(jdbc.queryForObject("SELECT state FROM quring_sandbox WHERE session_id = ?", String.class, c)).isEqualTo("LATER");
    }
}
