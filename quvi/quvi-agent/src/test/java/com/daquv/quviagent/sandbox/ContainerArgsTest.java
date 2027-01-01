package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import com.daquv.quviagent.adapter.SandboxTier;

/**
 * invariant — a session's container has no network, a read-only root, no capabilities, and mounts only that
 * session's workspace volume (writable, with the uploaded originals root-owned and read-only); no host path and no docker socket reaches it, and a
 * channel process receives its environment by name only so no value is on argv. A command's end is told apart from what
 * it says.
 *
 * Rule: SBX-I3, SBX-I4, SBX-C2
 */
class ContainerArgsTest {

    private static final SandboxSettings SETTINGS = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1",
            256, "64m", Duration.ofHours(2), Duration.ofDays(7), "", DockerConnection.local(), false);

    @Test
    void theContainerIsClosedOnEverySide() {
        List<String> run = ContainerArgs.run("quvi-sbx-c1", "c1", SETTINGS, "1000:1000");

        assertThat(run).containsSubsequence("--network", "none");
        assertThat(run).contains("--read-only", "--init");
        assertThat(run).containsSubsequence("--cap-drop", "ALL");
        assertThat(run).containsSubsequence("--security-opt", "no-new-privileges");
        assertThat(run).containsSubsequence("--user", "1000:1000");
        assertThat(run).containsSubsequence("--memory", "1g", "--memory-swap", "1g");
        assertThat(run).containsSubsequence("--pids-limit", "256");
        assertThat(run).doesNotContain("--privileged", "-v", "--volume", "--publish", "-p", "--pid", "--ipc", "--device");
        assertThat(run).noneMatch(a -> a.contains("docker.sock"));
        assertThat(run.get(run.size() - 1)).isEqualTo("img:1");
    }

    // incident — 2026-12-25: 정하지 않은 배포에 걸린 1g 상한에서 Claude Code 가 죽고, 스레드 256 상한에서 시험이 멈췄다.
    @Test
    void aDeploymentThatNamesNoMemoryOrProcessCeilingHasNone() {
        assertThat(ContainerArgs.run("quvi-sbx-c1", "c1", SandboxSettings.read(new MockEnvironment()), "1000:1000"))
                .doesNotContain("--memory", "--memory-swap", "--pids-limit");
    }

    @Test
    void onlyTheSessionsVolumeIsMountedAndItIsWritableThroughout() {
        List<String> run = ContainerArgs.run("quvi-sbx-c1", "c1", SETTINGS, "1000:1000");

        List<String> mounts = new java.util.ArrayList<>();
        for (int i = 0; i < run.size() - 1; i++) {
            if (run.get(i).equals("--mount")) {
                mounts.add(run.get(i + 1));
            }
        }
        assertThat(mounts).containsExactly("type=volume,src=quvi-sbx-c1,dst=/work");
    }

    @Test
    void theHomeIsInTheVolumeWhereNoWorkspaceListingLooks() {
        assertThat(ContainerArgs.run("quvi-sbx-c1", "c1", SETTINGS, "1000:1000"))
                .containsSubsequence("-e", "HOME=/work/.orchestrator/home").doesNotContain("HOME=/tmp");
    }

    @Test
    void theVolumeIsANamedVolumeThatPointsAtNoHostPath() {
        List<String> create = ContainerArgs.volumeCreate("quvi-sbx-c1", "c1");

        assertThat(create).containsSubsequence("volume", "create", "--driver", "local");
        assertThat(String.join(" ", create)).doesNotContain("device=").doesNotContain("o=bind").doesNotContain("/srv");
    }

    @Test
    void theFileWriterIsClosedLikeTheSandboxAndTakesOnlyTheThreeCapabilitiesItNeeds() {
        List<String> write = ContainerArgs.volumeWrite("quvi-sbx-c1", SETTINGS, 1000, 1000, 0);

        assertThat(write).containsSubsequence("run", "--rm", "-i", "--network", "none", "--read-only", "--cap-drop", "ALL");
        assertThat(write).containsSubsequence("--cap-add", "CHOWN", "--cap-add", "DAC_OVERRIDE", "--cap-add", "FOWNER");
        assertThat(write).containsSubsequence("--security-opt", "no-new-privileges", "--user", "0:0");
        assertThat(write).containsSubsequence("--mount", "type=volume,src=quvi-sbx-c1,dst=/work");
        assertThat(write).containsSubsequence("--pids-limit", "256", "--memory", "1g", "--memory-swap", "1g", "--cpus", "1");
        assertThat(write).doesNotContain("--privileged").doesNotContain("--network=host");
        // the only mount is the conversation's volume — no host path, no socket
        List<String> mounts = new java.util.ArrayList<>();
        for (int i = 0; i < write.size() - 1; i++) {
            if (List.of("--mount", "-v", "--volume").contains(write.get(i))) {
                mounts.add(write.get(i + 1));
            }
        }
        assertThat(mounts).containsExactly("type=volume,src=quvi-sbx-c1,dst=/work");
        assertThat(write).endsWith("sh", "1000", "1000", "0");
    }

    @Test
    void theFileWritersScriptIsFixedAndTakesTheOwnerAsArguments() {
        String script = ContainerArgs.volumeWrite("v", SETTINGS, 1000, 2000, 0).get(
                ContainerArgs.volumeWrite("v", SETTINGS, 1000, 2000, 0).indexOf("-c") + 1);

        assertThat(script).contains("tar -xf - -C /work").contains("find /work/outputs -ignore_readdir_race -type l -delete")
                .contains("realpath -m").contains("$1:$2").doesNotContain("1000").doesNotContain("2000");
    }

    @Test
    void theWorkRootIsRootOwnedAndStickySoUploadedOriginalsCannotBeChangedOrRemovedByTheContainerUser() {
        String script = ContainerArgs.volumeWrite("v", SETTINGS, 1000, 2000, 0).get(
                ContainerArgs.volumeWrite("v", SETTINGS, 1000, 2000, 0).indexOf("-c") + 1);

        assertThat(script).contains("chown root:root /work").contains("chmod 1777 /work")
                .contains("chown \"$1:$2\" /work/outputs /work/.orchestrator /work/.orchestrator/home");
    }

    @Test
    void theListingAndTheTakeRunInsideTheSandboxContainer() {
        assertThat(ContainerArgs.execList("n")).startsWith("exec").contains("n");
        // originals and outputs/ only: tools and caches installed in the volume are not walked on every command
        assertThat(String.join(" ", ContainerArgs.execList("n"))).contains("find /work").contains("-user root")
                .contains("-path '/work/outputs/*'").contains("-type f -printf");
        assertThat(ContainerArgs.execTake("n")).containsSubsequence("exec", "-i", "n", "tar", "-c", "-f", "-");
        assertThat(ContainerArgs.execTake("n")).contains("--no-recursion", "--verbatim-files-from");
    }

    @Test
    void aMemoryAndCpuLeftEmptyAreNotPassed() {
        SandboxSettings open = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "", "", 0, "64m", null, null, "",
                DockerConnection.local(), false);

        assertThat(ContainerArgs.run("n", "c", open, "1:1")).doesNotContain("--memory", "--cpus", "--pids-limit");
    }

    @Test
    void theScriptTravelsOnStdinNotOnArgv() {
        List<String> exec = ContainerArgs.execScript("quvi-sbx-c1", "x1", 20);

        assertThat(exec).containsSubsequence("timeout", "-k", "2", "20", "bash", "-c");
        assertThat(String.join(" ", exec)).doesNotContain("rm -rf");
        assertThat(ContainerArgs.execScript("quvi-sbx-c1", "x1", 0)).doesNotContain("timeout");
    }

    @Test
    void aCommandThatEndsSaysSoApartFromItsOwnOutput() throws Exception {
        assertThat(ran("echo out; echo err >&2; exit 3", 20)).isEqualTo("3|out\nerr\n|" + ContainerArgs.ENDED);
        assertThat(ran("trap 'exit 0' EXIT; grep x /dev/null", 0)).isEqualTo("0||" + ContainerArgs.ENDED);
        assertThat(ran("echo x >&3", 0)).startsWith("1|").endsWith("|" + ContainerArgs.ENDED);
        assertThat(ran("sleep 30", 1)).isEqualTo("124||" + ContainerArgs.ENDED);
        // a command that does not stop at the limit is still ended, and one that ends its shell is a signal's code
        assertThat(ran("trap '' TERM; sleep 30; sleep 30", 1)).isEqualTo("137||" + ContainerArgs.ENDED);
        assertThat(ran("kill -KILL $$", 0)).isEqualTo("137||" + ContainerArgs.ENDED);
        assertThat(ran("kill -KILL $PPID", 0)).isEqualTo("137||");
    }

    private static String ran(String script, long seconds) throws Exception {
        List<String> exec = ContainerArgs.execScript("box", "x1", seconds);
        Process p = new ProcessBuilder(exec.subList(exec.indexOf("box") + 1, exec.size())).start();
        try (var in = p.getOutputStream()) {
            in.write(script.getBytes());
        }
        String out = new String(p.getInputStream().readAllBytes());
        String err = new String(p.getErrorStream().readAllBytes());
        return p.waitFor() + "|" + out + "|" + err;
    }

    /** incident — 2026-12-26: a command left running was refused by the provider's proxy, which carries nothing else (#12574). */
    @Test
    void aCommandTheAppStartsGoesThroughTheImagesOwnProxyAndNotTheProvidersWhereThereAreBoth(@TempDir Path dir) throws Exception {
        String provider = "http://provider:3128";
        String own = "http://127.0.0.1:18480";
        for (boolean both : List.of(true, false)) {
            Path left = dir.resolve("left-" + both);
            List<String> run = ContainerArgs.execScript("c", "x1", 0);
            List<String> leave = List.of("bash", "-c", ContainerArgs.LEAVE_SCRIPT, "leave", left.toString());
            for (List<String> command : List.of(run.subList(run.indexOf("bash"), run.size()), leave)) {
                ProcessBuilder b = new ProcessBuilder(command);
                for (String name : List.of("HTTPS_PROXY", "HTTP_PROXY", "https_proxy", "http_proxy")) {
                    b.environment().put(name, provider);
                }
                b.environment().put("QUVI_NET_UPSTREAM", provider);
                b.environment().remove("QUVI_NET_PROXY");
                if (both) {
                    b.environment().put("QUVI_NET_PROXY", own);
                }
                Process p = b.start();
                try (var in = p.getOutputStream()) {
                    in.write("echo $HTTPS_PROXY $HTTP_PROXY $https_proxy $http_proxy".getBytes());
                }
                String said = new String(p.getInputStream().readAllBytes()).strip();
                assertThat(p.waitFor(10, TimeUnit.SECONDS)).isTrue();
                if (command == leave) {
                    for (int i = 0; i < 100 && !Files.exists(left.resolve("exit")); i++) {
                        Thread.sleep(50);
                    }
                    said = Files.readString(left.resolve("output")).strip();
                }
                String expected = both ? own : provider;
                assertThat(said).isEqualTo(String.join(" ", expected, expected, expected, expected));
            }
        }
    }

    @Test
    void theKillEndsEveryProcessOfItsOwnCommandAndNoOther() throws Exception {
        assumeTrue(Files.isReadable(Path.of("/proc/self/environ")), "needs /proc");
        Process stopped = command("x1");
        Process other = command("x2");
        try {
            List<ProcessHandle> children = awaitChildren(stopped);

            List<String> kill = ContainerArgs.killScript("c", "x1");
            Process killer = new ProcessBuilder(kill.subList(2, kill.size())).redirectErrorStream(true).start();

            assertThat(killer.waitFor(20, TimeUnit.SECONDS)).isTrue();
            assertThat(killer.exitValue()).isZero();
            assertThat(stopped.waitFor(5, TimeUnit.SECONDS)).isTrue();
            for (ProcessHandle child : children) {
                child.onExit().get(5, TimeUnit.SECONDS);
            }
            assertThat(other.isAlive()).isTrue();
        } finally {
            for (Process p : List.of(stopped, other)) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
        }
    }

    private static Process command(String execId) throws IOException {
        ProcessBuilder b = new ProcessBuilder("bash", "-c", "sleep 60 & sleep 60; echo late");
        List<String> exec = ContainerArgs.execScript("c", execId, 0);
        String[] marker = exec.get(exec.indexOf("-e") + 1).split("=", 2);
        b.environment().put(marker[0], marker[1]);
        return b.redirectErrorStream(true).start();
    }

    private static List<ProcessHandle> awaitChildren(Process p) throws InterruptedException {
        for (int i = 0; i < 500 && p.children().count() < 2; i++) {
            Thread.sleep(10);
        }
        assertThat(p.children().count()).isEqualTo(2);
        return p.children().toList();
    }

    @Test
    void aChannelsEnvironmentIsNamedNeverValued() {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("CLAUDE_CONFIG_DIR", "/secret/dir");
        env.put("TOKEN", "tok-123");

        List<String> exec = ContainerArgs.execChannel("n", env, List.of("node", "attach.js"));

        assertThat(exec).containsSubsequence("-e", "CLAUDE_CONFIG_DIR", "-e", "TOKEN", "n", "node", "attach.js");
        assertThat(String.join(" ", exec)).doesNotContain("tok-123").doesNotContain("/secret/dir");
    }

    @Test
    void aChannelCannotPointTheDockerClientElsewhere() {
        assertThatThrownBy(() -> ContainerArgs.execChannel("n", Map.of("DOCKER_HOST", "tcp://evil"), List.of("x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ContainerArgs.execChannel("n", Map.of("A=B", "x"), List.of("x")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void namesStayDistinctWhenTheSafePartIsCut() {
        String a = "c".repeat(60) + "-one";
        String b = "c".repeat(60) + "-two";

        assertThat(ContainerArgs.name(a)).isNotEqualTo(ContainerArgs.name(b));
        assertThat(ContainerArgs.name("conv/with space")).matches("quvi-sbx-[A-Za-z0-9_.-]+");
    }

    @Test
    void aNamedNetworkReplacesNoneAndNothingElseOpens() {
        SandboxSettings named = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "", DockerConnection.local(), false, "tools-only");

        List<String> run = ContainerArgs.run("quvi-sbx-c1", "c1", named, "1000:1000");

        assertThat(run).containsSubsequence("--network", "tools-only");
        assertThat(run).doesNotContain("none", "--publish", "-p", "--add-host");
        assertThat(run).containsSubsequence("--cap-drop", "ALL").contains("--read-only");
        assertThat(ContainerArgs.layoutOf(named)).isNotEqualTo(ContainerArgs.layoutOf(SETTINGS));
    }

    @Test
    void aPackageMirrorIsOnlyEnvironmentNamesAndChangesTheLayout() {
        SandboxSettings mirrored = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "", DockerConnection.local(), false, "", "http://mirror.internal:8080/");

        List<String> run = ContainerArgs.run("quvi-sbx-c1", "c1", mirrored, "1000:1000");

        assertThat(run).containsSubsequence("-e", "GOPROXY=http://mirror.internal:8080/go");
        assertThat(run).containsSubsequence("-e", "npm_config_registry=http://mirror.internal:8080/npm/");
        assertThat(run).containsSubsequence("-e", "PIP_INDEX_URL=http://mirror.internal:8080/pypi/simple");
        assertThat(run).containsSubsequence("--network", "none");
        assertThat(ContainerArgs.layoutOf(mirrored)).isNotEqualTo(ContainerArgs.layoutOf(SETTINGS));
        assertThat(ContainerArgs.run("quvi-sbx-c1", "c1", SETTINGS, "1000:1000")).noneMatch(a -> a.startsWith("GOPROXY"));
    }

    private static SandboxSettings viaPc(String direct) {
        return new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m", Duration.ofHours(2), Duration.ofDays(7),
                "", DockerConnection.local(), false, "tools-only", "http://mirror.internal:8080", "", "", "ws://10.0.0.5:8031/", direct);
    }

    @Test
    void theStandardContainerGetsTheLocalProxyTheDoorAndTheTokenAndNothingGoesThroughItThatTheWallAlreadyOpens() {
        List<String> run = ContainerArgs.run("quvi-sbx-c1", "c1", viaPc("github.example"), SandboxEnvironment.standard(viaPc("")), "1000:1000", false, "TOKEN");

        for (String key : List.of("HTTPS_PROXY", "HTTP_PROXY", "https_proxy", "http_proxy")) {
            assertThat(run).containsSubsequence("-e", key + "=http://127.0.0.1:18480");
        }
        assertThat(run).containsSubsequence("-e", "QUVI_NET_RELAY_URL=ws://10.0.0.5:8031").containsSubsequence("-e", "QUVI_NET_TOKEN=TOKEN");
        String direct = "localhost,127.0.0.1,mirror.internal,10.0.0.5,github.example";
        assertThat(run).containsSubsequence("-e", "NO_PROXY=" + direct).containsSubsequence("-e", "QUVI_NET_DIRECT=" + direct);
        // the wall is the same: the proxy adds no way out
        assertThat(run).containsSubsequence("--network", "tools-only").doesNotContain("--publish", "-p", "--add-host");
    }

    @Test
    void noDoorNoTokenOrAProfilesImageGetsNoProxy() {
        SandboxSettings open = viaPc("");
        SandboxSettings noDoor = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m", Duration.ofHours(2),
                Duration.ofDays(7), "", DockerConnection.local(), false);
        SandboxProfile profile = new SandboxProfile("p1", "java", "", "jvm:1", Map.of(), Map.of());

        assertThat(ContainerArgs.run("n", "c1", noDoor, SandboxEnvironment.standard(noDoor), "1:1", false, "TOKEN"))
                .noneMatch(a -> a.startsWith("HTTPS_PROXY") || a.startsWith("QUVI_NET"));
        assertThat(ContainerArgs.run("n", "c1", open, SandboxEnvironment.standard(open), "1:1", false, ""))
                .noneMatch(a -> a.startsWith("HTTPS_PROXY") || a.startsWith("QUVI_NET"));
        assertThat(ContainerArgs.run("n", "c1", open, SandboxEnvironment.of(open, profile), "1:1", false, "TOKEN"))
                .as("a profile's image may carry no proxy: a proxy variable would close every connection")
                .noneMatch(a -> a.startsWith("HTTPS_PROXY=http://127.0.0.1:18480") || a.startsWith("QUVI_NET"));
    }

    @Test
    void theDoorChangesTheLayoutSoAContainerMadeWithoutItIsReplaced() {
        assertThat(ContainerArgs.layoutOf(viaPc(""))).isNotEqualTo(ContainerArgs.layoutOf(
                new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m", Duration.ofHours(2), Duration.ofDays(7),
                        "", DockerConnection.local(), false, "tools-only", "http://mirror.internal:8080")));
    }

    private static SandboxSettings withRemoteDoor() {
        return new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m", Duration.ofHours(2), Duration.ofDays(7),
                "", DockerConnection.local(), false, "tools-only", "", "", "", "ws://10.0.0.5:8031/", "", "http://10.0.0.5:8032/");
    }

    @Test
    void theStandardContainerGetsTheRemoteCallDoorAndTheConversationsValueAndSoDoesAProfilesImage() {
        SandboxSettings s = withRemoteDoor();
        List<String> run = ContainerArgs.run("n", "c1", s, SandboxEnvironment.standard(s), "1:1", false, "NET", "REMOTE");

        assertThat(run).containsSubsequence("-e", "QUVI_REMOTE_URL=http://10.0.0.5:8032").containsSubsequence("-e", "QUVI_REMOTE_TOKEN=REMOTE");
        assertThat(run.stream().filter(a -> a.startsWith("NO_PROXY=")).findFirst().orElseThrow())
                .as("the door is reached directly, never through the PC").contains("10.0.0.5");
        assertThat(ContainerArgs.run("n", "c1", s, SandboxEnvironment.standard(s), "1:1", false, "NET", ""))
                .noneMatch(a -> a.startsWith("QUVI_REMOTE"));
        SandboxProfile profile = new SandboxProfile("p1", "java", "", "jvm:1", Map.of(), Map.of());
        assertThat(ContainerArgs.run("n", "c1", s, SandboxEnvironment.of(s, profile), "1:1", false, "NET", "REMOTE"))
                .as("an image that carries quring's ssh needs both, or it says the conversation has no remote server")
                .contains("QUVI_REMOTE_URL=http://10.0.0.5:8032", "QUVI_REMOTE_TOKEN=REMOTE");
        assertThat(ContainerArgs.layoutOf(s, SandboxEnvironment.of(s, profile)))
                .as("a profile's container made before it was given the door is replaced")
                .isNotEqualTo(ContainerArgs.layoutOf(s) + "%" + SandboxEnvironment.of(s, profile).fingerprint());
        assertThat(ContainerArgs.layoutOf(s)).isNotEqualTo(ContainerArgs.layoutOf(viaPc("")));
    }

    @Test
    void aTurnsRemoteDirectoriesGoBeforeItsScriptQuotedAsOneWordAndATurnWithNoneClearsThem() {
        assertThat(ContainerArgs.remoteDirsLine("[{\"alias\":\"web1\",\"dir\":\"/srv/it's\"}]"))
                .isEqualTo("export QUVI_REMOTE_DIRS='[{\"alias\":\"web1\",\"dir\":\"/srv/it'\\''s\"}]'\n");
        assertThat(ContainerArgs.remoteDirsLine(null)).isEqualTo("unset QUVI_REMOTE_DIRS\n");
    }
}
