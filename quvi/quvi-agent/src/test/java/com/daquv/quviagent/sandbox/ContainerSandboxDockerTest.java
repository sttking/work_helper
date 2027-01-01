package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.shell.ShellLimits;

/**
 * boundary — a session's container on a real docker. It runs only with
 * {@code -Dquvi.sandbox.docker.image=<an image with bash and coreutils, e.g. the sandbox image>} and a docker the
 * test user can reach; CI does not need it ({@code @Tag("docker")}). It locks: one container and one volume per
 * session made and reused, a file written under outputs/ comes back to the workspace over a tar stream, the uploads and
 * the root are read-only while the rest of the volume (the home included) is writable and never reaches the workspace, no network, no docker socket, the files survive a restart of the agent and an
 * idle stop, and the session's removal leaves neither container nor volume. {@code -Dquvi.sandbox.docker.host} points it
 * at a docker on another box — the same tests, because there is one way to move files.
 *
 * Rule: SBX-I2, SBX-I3, SBX-I4
 */
@Tag("docker")
@EnabledIfSystemProperty(named = "quvi.sandbox.docker.image", matches = ".+")
class ContainerSandboxDockerTest {

    private static final ShellLimits LIMITS = new ShellLimits(100_000, 1_000_000, 1_000_000, Duration.ofSeconds(30), 1_000_000, 10);

    @TempDir
    Path root;

    SessionWorkspaceService files;
    ContainerExecutor executor;
    SandboxSettings settings;
    String session = "it-" + Long.toHexString(System.nanoTime());

    @BeforeEach
    void setUp() {
        files = SessionWorkspaceService.at(root, 1 << 20, 7);
        settings = new SandboxSettings(SandboxTier.TIER_1, System.getProperty("quvi.sandbox.docker", "docker"),
                System.getProperty("quvi.sandbox.docker.image"), "256m", "1", 128, "16m", Duration.ofHours(2),
                Duration.ofDays(7), "", connection(), false);
        executor = new ContainerExecutor(files, new CliDocker(settings.docker(), settings.connection()), settings,
                new InMemorySandboxRecords(), new AgentInstance("it", "boot"), Clock.systemUTC());
    }

    // -Dquvi.sandbox.docker.host=ssh://user@box (or tcp://box:2376 with .cert.path/.tls.verify) runs the same tests on another box's docker.
    private static DockerConnection connection() {
        return new DockerConnection(System.getProperty("quvi.sandbox.docker.host", ""),
                System.getProperty("quvi.sandbox.docker.cert.path", ""), Boolean.getBoolean("quvi.sandbox.docker.tls.verify"));
    }

    @AfterEach
    void tearDown() {
        executor.discard("u1", session);
    }

    private ExecResult run(String script) throws Exception {
        return executor.run(new ExecRequest("u1", session, script, LIMITS));
    }

    @Test
    void oneContainerPerSessionReusedAndRemovedWithItsVolume() throws Exception {
        String first = run("hostname").output();
        String second = run("hostname").output();

        assertThat(first).isEqualTo(second).isNotBlank();
        executor.discard("u1", session);
        DockerResult left = new CliDocker("docker").run(List.of("ps", "-a", "-q", "--filter",
                "label=" + ContainerArgs.LABEL_SESSION + "=" + session), Duration.ofSeconds(30));
        assertThat(left.output().trim()).isEmpty();
        DockerResult volume = new CliDocker("docker").run(List.of("volume", "ls", "-q", "--filter",
                "label=" + ContainerArgs.LABEL_SESSION + "=" + session), Duration.ofSeconds(30));
        assertThat(volume.output().trim()).isEmpty();
    }

    @Test
    void aFileWrittenUnderOutputsComesBackToTheWorkspaceAndTheRestIsReadOnly() throws Exception {
        files.put("u1", session, "in.txt", "uploaded".getBytes());

        ExecResult written = run("echo made > outputs/out.txt && cat in.txt");
        ExecResult overwrite = run("echo x > in.txt");
        ExecResult rootWrite = run("touch /etc/x");

        assertThat(written.exitCode()).isZero();
        assertThat(written.output()).contains("uploaded");
        assertThat(Files.readString(files.directory("u1", session).resolve("outputs/out.txt"))).isEqualTo("made\n");
        assertThat(overwrite.exitCode()).isNotZero();
        assertThat(rootWrite.exitCode()).isNotZero();
        assertThat(Files.readString(files.directory("u1", session).resolve("in.txt"))).isEqualTo("uploaded");
    }

    @Test
    void aToolInstalledInTheHomeServesTheNextCommandAndNeverReachesTheWorkspace() throws Exception {
        files.put("u1", session, "in.txt", "uploaded".getBytes());

        ExecResult install = run("mkdir -p $HOME/bin /work/.tools && printf '#!/bin/sh\\necho tool-ok\\n' > $HOME/bin/tool "
                + "&& chmod +x $HOME/bin/tool && echo cached > $HOME/.cache-probe && echo built > /work/.tools/built");
        ExecResult use = run("$HOME/bin/tool && cat $HOME/.cache-probe /work/.tools/built && echo $HOME");
        ExecResult removeOriginal = run("rm -f in.txt; mv in.txt moved.txt; test -f in.txt && echo still");
        ExecResult rewriteOriginal = run("echo x >> in.txt");

        assertThat(install.exitCode()).isZero();
        assertThat(use.output()).isEqualTo("tool-ok\ncached\nbuilt\n/work/.orchestrator/home\n");
        assertThat(removeOriginal.output()).contains("still");
        assertThat(rewriteOriginal.exitCode()).isNotZero();
        assertThat(Files.readString(files.directory("u1", session).resolve("in.txt"))).isEqualTo("uploaded");
        assertThat(files.list("u1", session)).extracting(Workspace.Entry::name).containsExactly("in.txt");
    }

    @Test
    void theFilesSurviveAnAgentRestartAndAnIdleStop() throws Exception {
        files.put("u1", session, "in.txt", "uploaded".getBytes());
        run("echo kept > outputs/kept.txt");

        ContainerExecutor restarted = new ContainerExecutor(files, new CliDocker(settings.docker(), settings.connection()),
                settings, new InMemorySandboxRecords(), new AgentInstance("it2", "boot"), Clock.systemUTC());
        ExecResult after = restarted.run(new ExecRequest("u1", session, "cat in.txt outputs/kept.txt", LIMITS));

        assertThat(after.output()).isEqualTo("uploadedkept\n");
        restarted.discard("u1", session);
    }

    @Test
    void theNetworkIsClosedAndNoDockerSocketIsThere() throws Exception {
        ExecResult net = run("ls /sys/class/net | tr '\\n' ' '; (exec 3<>/dev/tcp/1.1.1.1/53) 2>&1; echo exit=$?");
        ExecResult sock = run("test -e /var/run/docker.sock; echo exit=$?");

        assertThat(net.output()).startsWith("lo").contains("exit=1");
        assertThat(sock.output()).contains("exit=1");
    }

    @Test
    void aRunPastItsTimeoutIsKilledInsideTheContainer() throws Exception {
        ExecResult result = executor.run(new ExecRequest("u1", session, "sleep 30; echo late",
                new ShellLimits(1000, 1_000_000, 1_000_000, Duration.ofSeconds(2), 1_000_000, 10)));

        assertThat(result.exitCode()).isEqualTo(124);
        assertThat(result.output()).doesNotContain("late");
    }

    @Test
    void anUnlimitedRunAPersonStopsIsKilledInsideTheContainer() throws Exception {
        run("true");
        Thread stopped = new Thread(() -> {
            try {
                executor.run(new ExecRequest("u1", session, "sleep 4321; echo late",
                        new ShellLimits(1000, 1_000_000, 1_000_000, Duration.ZERO, 1_000_000, 10)));
            } catch (IOException e) {
                // the stop ends the call this way
            }
        });
        stopped.start();
        String look = "cat /proc/[0-9]*/cmdline 2>/dev/null | tr '\\0' ' ' | grep -c 'sleep 432[1]'";
        for (int i = 0; i < 50 && run(look).exitCode() != 0; i++) {
            Thread.sleep(100);
        }
        assertThat(run(look).exitCode()).isZero();

        stopped.interrupt();
        stopped.join(30_000);

        assertThat(stopped.isAlive()).isFalse();
        assertThat(run(look).exitCode()).isEqualTo(1);
    }
}
