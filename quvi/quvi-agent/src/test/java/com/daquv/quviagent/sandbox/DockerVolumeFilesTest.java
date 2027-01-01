package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.runtime.loop.TurnFailures;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;

/**
 * boundary — the tar that goes into and comes out of a conversation's volume over docker's standard streams: what is sent
 * (owner, folders, the removal list), what is read back (only the regular files asked for) and how the volume's listing is
 * parsed, a file whose name cannot be read being told and not lost. No host path is on any command, and only the removal list this carry sent removes anything: a file left in the
 * volume never does.
 *
 * Rule: SBX-I4, SBX-I12
 */
class DockerVolumeFilesTest {

    @TempDir
    Path dir;

    FakeDocker docker = new FakeDocker();
    SandboxSettings settings = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m",
            Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), false);
    DockerVolumeFiles volume = new DockerVolumeFiles(docker, settings);

    private static byte[] nul(String... parts) {
        return String.join("\0", parts).concat("\0").getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, byte[]> read(byte[] tar) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (TarArchiveInputStream in = new TarArchiveInputStream(new ByteArrayInputStream(tar), "UTF-8")) {
            for (TarArchiveEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                out.put(e.getName() + "|" + e.getUserId() + ":" + e.getGroupId() + "|" + Integer.toOctalString(e.getMode()),
                        in.readAllBytes());
            }
        }
        return out;
    }

    @Test
    void theFilesGoInAsATarWhereOutputsAndHomeAreTheContainerUsersAndTheRestIsRootsReadOnly() throws Exception {
        Path a = Files.writeString(dir.resolve("a.txt"), "alpha");
        Path b = Files.writeString(dir.resolve("b.txt"), "beta");
        Path c = Files.writeString(dir.resolve("c.txt"), "gamma");
        docker.nextStreamOut = nul("a.txt", "5", "1.5", "outputs/x/b.txt", "4", "2.5");

        Map<String, String> listing = volume.put("vol", "1000:1000", List.of(
                new VolumeFiles.Upload("a.txt", a, 5, 1_000_000L),
                new VolumeFiles.Upload("outputs/x/b.txt", b, 4, 2_000_000L),
                new VolumeFiles.Upload(".orchestrator/acct/c.txt", c, 5, 3_000_000L),
                new VolumeFiles.Upload("docs/d.txt", c, 5, 3_000_000L)), List.of("old.txt"));

        FakeDocker.Stream sent = docker.streams.get(0);
        assertThat(sent.args()).containsSubsequence("run", "--rm", "-i").containsSubsequence("--mount",
                "type=volume,src=vol,dst=/work").endsWith("sh", "1000", "1000", "8");
        assertThat(String.join(" ", sent.args())).doesNotContain(dir.toString());
        assertThat(new String(sent.stdin(), 0, 8, StandardCharsets.UTF_8)).isEqualTo("old.txt\n");
        Map<String, byte[]> tar = read(Arrays.copyOfRange(sent.stdin(), 8, sent.stdin().length));
        assertThat(tar).containsKeys("a.txt|0:0|444", "docs/|0:0|755", "docs/d.txt|0:0|444",
                "outputs/|1000:1000|755", "outputs/x/|1000:1000|755", "outputs/x/b.txt|1000:1000|644",
                ".orchestrator/|1000:1000|755", ".orchestrator/acct/c.txt|1000:1000|644");
        assertThat(new String(tar.get("outputs/x/b.txt|1000:1000|644"))).isEqualTo("beta");
        assertThat(listing).containsEntry("a.txt", "5|1.5").containsEntry("outputs/x/b.txt", "4|2.5");
    }

    @Test
    void onlyTheListThisCarryBringsRemoves_aListLeftAtTheVolumesRootDoesNot() throws Exception {
        Path box = Files.createDirectory(dir.resolve("box"));
        Path a = Files.writeString(dir.resolve("a.txt"), "alpha");
        VolumeFiles real = new DockerVolumeFiles(new LocalDocker(box), settings);
        real.put("vol", "1000:1000", List.of(new VolumeFiles.Upload("a.txt", a, 5, 1_000_000L),
                new VolumeFiles.Upload("보고서/old.txt", a, 5, 1_000_000L)), List.of());
        Files.writeString(box.resolve(".quring-remove"), "a.txt\n");

        real.put("vol", "1000:1000", List.of(new VolumeFiles.Upload("b.txt", a, 5, 1_000_000L)), List.of());

        assertThat(box.resolve("a.txt")).hasContent("alpha");
        assertThat(box.resolve("b.txt")).hasContent("alpha");

        real.put("vol", "1000:1000", List.of(new VolumeFiles.Upload("c.txt", a, 5, 1_000_000L)), List.of("보고서/old.txt"));

        assertThat(box.resolve("보고서/old.txt")).doesNotExist();
        assertThat(box.resolve("a.txt")).hasContent("alpha");
        assertThat(box.resolve("c.txt")).hasContent("alpha");
    }

    @Test
    void anOwnerThatIsNotNumericIsRefusedBeforeDockerIsCalled() {
        assertThatThrownBy(() -> volume.put("vol", "app:app", List.of(), List.of()))
                .isInstanceOf(SandboxUnavailableException.class);
        assertThat(docker.streams).isEmpty();
    }

    @Test
    void aFailedWriteIsAnErrorAndSaysWhy() {
        docker.nextStream = new DockerResult(125, "image not found", 15, false);

        assertThatThrownBy(() -> volume.put("vol", "1000:1000", List.of(), List.of())).isInstanceOf(IOException.class)
                .hasMessageContaining("image not found");
    }

    @Test
    void theListingKeepsNamesAndSkipsOnesItCannotSendBack() throws Exception {
        docker.nextStreamOut = nul("outputs/a b.txt", "3", "9.0", "outputs/bad\nname", "1", "1.0", "outputs/�", "1", "1.0",
                "x.txt", "notanumber", "1.0");

        Map<String, String> listing = volume.list("box").files();

        assertThat(listing).containsOnlyKeys("outputs/a b.txt");
        assertThat(docker.streams.get(0).args()).startsWith("exec").contains("box");
    }

    @Test
    void aFileWhoseNameCannotBeReadStaysInTheVolumeAndIsToldByWhatCanBeRead() throws Exception {
        Path box = Files.createDirectories(dir.resolve("box/outputs")).getParent();
        SessionWorkspaceService files = SessionWorkspaceService.at(dir.resolve("workspace"), 1 << 20, 7);
        WorkspaceSync sync = new WorkspaceSync(files, new DockerVolumeFiles(new LocalDocker(box), settings));
        // "가" and "나" as an old zip names them, and a line break
        inShell(box, "printf x > \"$(printf 'outputs/보고-\\260\\241.txt')\"; printf x > \"$(printf 'outputs/보고-\\263\\252.txt')\"; "
                + "printf x > \"$(printf 'outputs/a\\nb.txt')\"; printf x > outputs/fine.txt");
        List<NotBrought> notes = new ArrayList<>();

        sync.pull("u1", "c1", "box", notes);

        assertThat(files.list("u1", "c1")).extracting(Workspace.Entry::name).containsExactly("outputs/fine.txt");
        assertThat(notes).extracting(NotBrought::reason).containsOnly(NotBrought.Reason.NAME);
        assertThat(notes).extracting(NotBrought::name).containsExactlyInAnyOrder("outputs/보고-\\xb0\\xa1.txt",
                "outputs/보고-\\xb3\\xaa.txt", "outputs/a\\x0ab.txt");
    }

    @Test
    void manyFilesWithUnreadableNamesAreToldByAFewNamesAndACount() throws Exception {
        Path box = Files.createDirectories(dir.resolve("box/outputs")).getParent();
        SessionWorkspaceService files = SessionWorkspaceService.at(dir.resolve("workspace"), 1 << 20, 7);
        WorkspaceSync sync = new WorkspaceSync(files, new DockerVolumeFiles(new LocalDocker(box), settings));
        inShell(box, "for i in 1 2 3 4 5 6 7 8; do printf x > \"$(printf 'outputs/\\260')$i.txt\"; done");
        List<NotBrought> notes = new ArrayList<>();

        sync.pull("u1", "c1", "box", notes);

        assertThat(notes).hasSize(6);
        assertThat(notes.get(5).note()).contains("(+3)").contains("not one a workspace file can have");
        assertThat(TurnFailures.notBrought(notes)).as("what the person sees counts every file").singleElement()
                .extracting(Entry.Failure::detail).asString().contains("outputs/\\xb05.txt").endsWith(" +3");
        assertThat(TurnFailures.notBrought(notes.subList(5, 6))).as("only the rest is new since the last turn").singleElement()
                .extracting(Entry.Failure::detail).isEqualTo("outputs/… (+3)");
    }

    @Test
    void anotherFileWithANameTheWorkspaceWouldChangeIsCountedBesideTheUnreadableOnes() throws Exception {
        Path box = Files.createDirectories(dir.resolve("box/outputs")).getParent();
        SessionWorkspaceService files = SessionWorkspaceService.at(dir.resolve("workspace"), 1 << 20, 7);
        WorkspaceSync sync = new WorkspaceSync(files, new DockerVolumeFiles(new LocalDocker(box), settings));
        inShell(box, "for i in 1 2 3 4 5 6 7 8; do printf x > \"$(printf 'outputs/\\260')$i.txt\"; done; printf x > 'outputs/.hidden'");
        List<NotBrought> notes = new ArrayList<>();

        sync.pull("u1", "c1", "box", notes);

        assertThat(notes).hasSize(7);
        assertThat(TurnFailures.notBrought(notes)).singleElement().extracting(Entry.Failure::detail).asString().endsWith(" +4");
    }

    private static void inShell(Path box, String script) throws Exception {
        // the script goes in as UTF-8 bytes whatever the JVM's own encoding for arguments is
        Process p = new ProcessBuilder("sh").directory(box.toFile()).start();
        try (OutputStream in = p.getOutputStream()) {
            in.write(script.getBytes(StandardCharsets.UTF_8));
        }
        assertThat(p.waitFor()).isZero();
    }

    @Test
    void onlyTheRegularFilesAskedForComeOutAndEverythingElseIsDropped() throws Exception {
        ByteArrayOutputStream tar = new ByteArrayOutputStream();
        try (TarArchiveOutputStream out = new TarArchiveOutputStream(tar, "UTF-8")) {
            put(out, "outputs/wanted.txt", "yes");
            put(out, "outputs/unasked.txt", "no");
            TarArchiveEntry link = new TarArchiveEntry("outputs/link", TarArchiveEntry.LF_SYMLINK);
            link.setLinkName("/etc/passwd");
            out.putArchiveEntry(link);
            out.closeArchiveEntry();
            put(out, "outputs/wanted.txt", "again");
        }
        docker.nextStreamOut = tar.toByteArray();
        Map<String, String> got = new LinkedHashMap<>();

        volume.take("box", List.of("outputs/wanted.txt", "outputs/link"),
                (name, size, in) -> got.put(name, new String(in.readNBytes((int) size))));

        assertThat(got).containsExactly(Map.entry("outputs/wanted.txt", "yes"));
        FakeDocker.Stream asked = docker.streams.get(0);
        assertThat(new String(asked.stdin())).isEqualTo("outputs/wanted.txt\noutputs/link\n");
        assertThat(asked.args()).containsSubsequence("exec", "-i", "box", "tar", "-c");
    }

    @Test
    void takingNothingCallsNothing() throws Exception {
        volume.take("box", List.of(), (n, s, in) -> {
            throw new AssertionError();
        });

        assertThat(docker.streams).isEmpty();
    }

    @Test
    void aTarThatFailsHardIsAnErrorButAChangedFileWarningIsNot() throws Exception {
        docker.nextStream = new DockerResult(2, "tar: boom", 9, false);
        assertThatThrownBy(() -> volume.take("box", List.of("outputs/a"), (n, s, in) -> { }))
                .isInstanceOf(IOException.class);

        docker.nextStream = new DockerResult(1, "tar: file changed as we read it", 9, false);
        List<String> names = new ArrayList<>();
        volume.take("box", List.of("outputs/a"), (n, s, in) -> names.add(n));
        assertThat(names).isEmpty();
    }

    @Test
    void theTarWeSendIsOneGnuTarReadsWithKoreanNamesAndTheOwnerWeSet() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(new ProcessBuilder("tar", "--version").start().waitFor() == 0);
        Path f = Files.writeString(dir.resolve("src.txt"), "내용");
        docker.nextStreamOut = new byte[0];

        volume.put("vol", "1234:5678", List.of(new VolumeFiles.Upload("outputs/보고서/월간 보고.txt", f, 6, 1_700_000_000_000L)),
                List.of());

        Path out = Files.createDirectory(dir.resolve("out"));
        Process tar = new ProcessBuilder("tar", "-xf", "-", "-C", out.toString(), "--no-same-owner").start();
        try (java.io.OutputStream in = tar.getOutputStream()) {
            in.write(docker.streams.get(0).stdin());
        }
        assertThat(tar.waitFor()).isZero();
        Path got = out.resolve("outputs/보고서/월간 보고.txt");
        assertThat(Files.readString(got)).isEqualTo("내용");
        assertThat(Files.getLastModifiedTime(got).toMillis()).isEqualTo(1_700_000_000_000L);
        Process list = new ProcessBuilder("tar", "-tvf", "-").start();
        try (java.io.OutputStream in = list.getOutputStream()) {
            in.write(docker.streams.get(0).stdin());
        }
        assertThat(new String(list.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).contains("1234/5678");
    }

    private static void put(TarArchiveOutputStream out, String name, String content) throws IOException {
        TarArchiveEntry e = new TarArchiveEntry(name);
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        e.setSize(bytes.length);
        out.putArchiveEntry(e);
        out.write(bytes);
        out.closeArchiveEntry();
    }
}
