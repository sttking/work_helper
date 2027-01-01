package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * boundary — the {@code docker} client as a process: the script goes in on stdin, output comes back capped and apart from the error output, a
 * slow call is killed at its limit, the client inherits only what it needs to find the daemon, and a channel process
 * receives its environment by value only through the client's own environment, never on argv.
 *
 * Rule: SBX-C2
 */
class CliDockerTest {

    @TempDir
    Path dir;

    Path fake;

    @BeforeEach
    void setUp() throws IOException {
        fake = dir.resolve("docker");
        Files.writeString(fake, """
                #!/bin/sh
                here=$(dirname "$0")
                printf '%s\\n' "$@" > "$here/argv"
                env | cut -d= -f1 | sort > "$here/envnames"
                printf '%s' "$TOKEN" > "$here/token"
                case "$1" in
                  exec)
                    case "$*" in
                      *slow*) sleep 30 ;;
                      *loud*) i=0; while [ $i -lt 5000 ]; do echo "line $i"; i=$((i+1)); done ;;
                      *) echo "out"; cat; echo "err" >&2 ;;
                    esac ;;
                  *) echo "ok" ;;
                esac
                """);
        Files.setPosixFilePermissions(fake, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    @Test
    void stdinGoesInAndStdoutComesBackApartFromStderr() throws Exception {
        DockerResult r = new CliDocker(fake.toString()).exec(List.of("exec", "-i", "c"), "the script\n",
                Duration.ofSeconds(10), 1000);

        assertThat(r.ok()).isTrue();
        assertThat(r.output()).isEqualTo("out\nthe script\n");
        assertThat(r.errors()).isEqualTo("err\n");
    }

    @Test
    void anOutputPastTheLimitIsCountedAndNotKept() throws Exception {
        DockerResult r = new CliDocker(fake.toString()).exec(List.of("exec", "-i", "loud"), "", Duration.ofSeconds(10), 100);

        assertThat(r.output()).hasSize(100);
        assertThat(r.outputChars()).isGreaterThan(5000);
    }

    @Test
    void aSlowCallIsKilledAtItsTimeout() throws Exception {
        long started = System.nanoTime();

        DockerResult r = new CliDocker(fake.toString()).exec(List.of("exec", "-i", "slow"), "", Duration.ofSeconds(1), 100);

        assertThat(r.timedOut()).isTrue();
        assertThat(r.ok()).isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(15));
    }

    @Test
    void theClientInheritsOnlyWhatItNeedsToFindTheDaemon() throws Exception {
        new CliDocker(fake.toString()).run(List.of("version"), Duration.ofSeconds(10));

        Set<String> allowed = Set.of("PATH", "HOME", "DOCKER_HOST", "DOCKER_CONFIG", "DOCKER_CONTEXT", "DOCKER_TLS_VERIFY",
                "DOCKER_CERT_PATH", "XDG_RUNTIME_DIR", "PWD", "SHLVL", "_", "OLDPWD", "TOKEN");
        assertThat(Files.readAllLines(dir.resolve("envnames"))).allMatch(allowed::contains);
    }

    @Test
    void aChannelProcessEchoesLinesAndItsEnvironmentValueNeverReachesArgv() throws Exception {
        SessionWorkspaceService files = SessionWorkspaceService.at(dir.resolve("ws"), 1 << 20, 7);
        FakeDocker control = new FakeDocker();
        TestClock clock = new TestClock(Instant.parse("2026-12-15T00:00:00Z"));
        SandboxSettings settings = new SandboxSettings(SandboxTier.TIER_1, fake.toString(), "img:1", "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), false);
        ContainerExecutor executor = new ContainerExecutor(files, control, settings, new InMemorySandboxRecords(),
                new AgentInstance("a", "b"), clock);

        try (SessionProcess channel = executor.launcher("u1", "c1").orElseThrow().start(
                new ProcessSpec(List.of("sidecar", "--flag"), Map.of("TOKEN", "s3cret-value"), null))) {
            channel.writeLine("hello");
            assertThat(channel.readLine()).isEqualTo("out");
            assertThat(channel.readLine()).isEqualTo("hello");

            // a channel that is open is work in the container: the idle stop leaves it
            clock.advance(Duration.ofHours(3));
            assertThat(executor.reap()).isZero();
        }

        assertThat(Files.readString(dir.resolve("argv"))).doesNotContain("s3cret-value").contains("exec").contains("TOKEN")
                .contains("sidecar");
        assertThat(Files.readString(dir.resolve("token"))).isEqualTo("s3cret-value");
        // released, it counts as used until now; after another idle window the stop may take it
        assertThat(executor.reap()).isZero();
        clock.advance(Duration.ofHours(3));
        assertThat(executor.reap()).isEqualTo(1);
    }

    @Test
    void aStreamCarriesBytesBothWaysAndKeepsTheErrorOutputApart() throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();

        DockerResult r = new CliDocker(fake.toString()).stream(List.of("exec", "-i", "n"),
                new java.io.ByteArrayInputStream(new byte[] {0, 1, (byte) 0xff, 10}), out, Duration.ofSeconds(10));

        assertThat(r.ok()).isTrue();
        assertThat(out.toByteArray()).isEqualTo(new byte[] {'o', 'u', 't', '\n', 0, 1, (byte) 0xff, 10});
        assertThat(r.output()).isEqualTo("err\n");
    }

    @Test
    void aStreamOutputPastTheReceiversLimitFailsTheCall() {
        java.io.OutputStream refusing = new java.io.OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("over the limit");
            }
        };

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new CliDocker(fake.toString()).stream(
                List.of("exec", "-i", "loud"), java.io.InputStream.nullInputStream(), refusing, Duration.ofSeconds(10)))
                .isInstanceOf(IOException.class).hasMessage("over the limit");
    }

    @Test
    void theConnectionOfTheSettingReachesTheClientAndAnErrorDoesNotShowIt() throws Exception {
        Path certs = dir.resolve("certs");
        DockerConnection remote = new DockerConnection("tcp://sandbox-box:2376", certs.toString(), true);
        CliDocker docker = new CliDocker(fake.toString(), remote);

        assertThat(docker.clientEnv()).containsEntry("DOCKER_HOST", "tcp://sandbox-box:2376")
                .containsEntry("DOCKER_CERT_PATH", certs.toString()).containsEntry("DOCKER_TLS_VERIFY", "1");
        assertThat(remote.toString()).doesNotContain("sandbox-box").doesNotContain("certs");
        assertThat(remote.scrub("x509 problem reading " + certs + "/key.pem from tcp://sandbox-box:2376"))
                .isEqualTo("x509 problem reading <cert-path>/key.pem from <docker-host>");

        docker.run(List.of("ps"), Duration.ofSeconds(10));
        assertThat(Files.readAllLines(dir.resolve("envnames"))).contains("DOCKER_HOST", "DOCKER_CERT_PATH", "DOCKER_TLS_VERIFY");
    }
}
