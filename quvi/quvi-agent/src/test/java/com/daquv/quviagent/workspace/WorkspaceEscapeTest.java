package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.workspace.shell.Shell;
import com.daquv.quviagent.workspace.shell.ShellLimits;
import com.daquv.quviagent.workspace.shell.ShellResult;

/**
 * Purpose: invariant — the workspace is a sandbox. Through the interpreter and through the upload path, a link, a `..`
 *          path, a zip entry, a zip bomb or a special file can neither read nor write outside the session folder, and
 *          nothing the agent writes lands outside outputs/. A failure never carries the host path.
 *          Mostly ported from the Bash and WriteFile tool tests of the original (this module has the interpreter and the
 *          service, not the tools); the link, zip-bomb and special-file cases through the interpreter are added here.
 */
class WorkspaceEscapeTest {

    private static final String USER = "u";
    private static final String SESSION = "s-1";

    @TempDir
    Path root;

    private SessionWorkspaceService ws;

    @BeforeEach
    void workspaceAtRoot() {
        ws = SessionWorkspaceService.at(root.resolve("ws"), 4 * 1024 * 1024, 7);
    }

    private Path session() {
        return root.resolve("ws").resolve(USER).resolve(SESSION);
    }

    private ShellResult bash(String command) throws IOException {
        Shell shell = new Shell(ws.open(USER, SESSION),
                new ShellLimits(4096, 20_000_000, 200_000_000, Duration.ofSeconds(20), 100_000_000, 500));
        return shell.run(command);
    }

    @Test
    void uploadsAreReadOnly_andNoPathLeavesTheWorkspace() throws Exception {
        ws.put(USER, SESSION, "mine.txt", "original".getBytes(StandardCharsets.UTF_8));
        Files.writeString(root.resolve("outside.txt"), "host file");

        List<ShellResult> refused = List.of(
                bash("echo x > mine.txt"),
                bash("sed -i 's/original/x/' mine.txt"),
                bash("mv mine.txt outputs/stolen.txt"),
                bash("rm mine.txt"),
                bash("echo x > outputs/../mine.txt"),
                bash("cat ../../../outside.txt"),
                bash("cat /etc/passwd"));

        assertThat(refused).allSatisfy(r -> assertThat(r.exitCode()).isNotZero());
        assertThat(refused.get(0).output()).contains("read-only");
        assertThat(Files.readString(session().resolve("mine.txt"))).isEqualTo("original");
        assertThat(refused.get(5).output()).doesNotContain("host file");
        assertThat(bash("cat mine.txt").exitCode()).as("읽기는 된다").isZero();
    }

    @Test
    void moveAndRemoveWorkInsideOutputs_andOutputsItselfStays() throws Exception {
        bash("mkdir -p outputs/old && echo a > outputs/old/page.html && echo b > outputs/other.html");

        ShellResult moved = bash("mkdir -p outputs/new && mv outputs/old/page.html outputs/new/page.html");
        ShellResult removed = bash("rm outputs/other.html");

        assertThat(moved.exitCode()).isZero();
        assertThat(Files.exists(session().resolve("outputs/new/page.html"))).isTrue();
        assertThat(removed.exitCode()).isZero();
        assertThat(bash("rm -r outputs").exitCode()).isNotZero();
        assertThat(Files.isDirectory(session().resolve("outputs"))).isTrue();
    }

    @Test
    void aLinkPlantedInOutputsIsNeitherReadNorWrittenThrough() throws Exception {
        Path target = root.resolve("host-secret.txt");
        Files.writeString(target, "host secret");
        Path hostDir = Files.createDirectory(root.resolve("host-dir"));
        Files.createDirectories(session().resolve("outputs"));
        // 샌드박스 계정의 명령이 남기는 것과 같은 모양의 링크 — 이 JVM 이 따라가면 거처 밖이 열린다.
        Files.createSymbolicLink(session().resolve("outputs/file-link"), target);
        Files.createSymbolicLink(session().resolve("outputs/dir-link"), hostDir);
        Files.createSymbolicLink(session().resolve("outputs/etc-link"), Path.of("/etc/passwd"));

        ShellResult read = bash("cat outputs/file-link");
        ShellResult readEtc = bash("cat outputs/etc-link");
        ShellResult overwrite = bash("echo changed > outputs/file-link");
        ShellResult intoDir = bash("echo x > outputs/dir-link/new.txt");
        ShellResult listed = bash("ls outputs");

        assertThat(read.exitCode()).isNotZero();
        assertThat(read.output()).doesNotContain("host secret");
        assertThat(readEtc.exitCode()).isNotZero();
        assertThat(readEtc.output()).doesNotContain("root:");
        assertThat(overwrite.exitCode()).isNotZero();
        assertThat(Files.readString(target)).as("링크를 따라 덮어쓰지 않는다").isEqualTo("host secret");
        assertThat(intoDir.exitCode()).isNotZero();
        assertThat(hostDir.resolve("new.txt")).doesNotExist();
        assertThat(listed.output()).doesNotContain("file-link").doesNotContain("dir-link").doesNotContain("etc-link");
        assertThat(ws.list(USER, SESSION)).isEmpty();
        assertThat(ws.resolveOutput(USER, SESSION, "file-link")).isEmpty();
    }

    @Test
    void aSpecialFileIsNeitherListedNorOpenedByTheService_andReadingItDoesNotBlock() throws Exception {
        Files.createDirectories(session().resolve("outputs"));
        Path fifo = session().resolve("outputs/pipe");
        Process made = new ProcessBuilder("mkfifo", fifo.toString()).redirectErrorStream(true).start();
        assumeTrue(made.waitFor(5, TimeUnit.SECONDS) && made.exitValue() == 0 && Files.exists(fifo), "mkfifo unavailable");

        long start = System.nanoTime();
        ShellResult read = bash("cat outputs/pipe");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).as("읽기를 기다리며 멈추지 않는다").isLessThan(Duration.ofSeconds(10));
        assertThat(read.exitCode()).isNotZero();
        assertThat(ws.list(USER, SESSION)).isEmpty();
        assertThat(ws.resolve(USER, SESSION, "outputs/pipe")).isEmpty();
    }

    @Test
    void aFailureNamesTheReasonWithoutTheHostPath() throws Exception {
        Files.createDirectories(session().resolve("outputs"));
        Files.writeString(session().resolve("outputs/site"), "a file, not a folder");

        ShellResult r = bash("echo hi > outputs/site/book.txt");

        assertThat(r.exitCode()).isNotZero();
        assertThat(r.output()).doesNotContain(root.toString()).doesNotContain(SESSION);
    }

    @Test
    void zipSlipEntriesAndAnAbsoluteEntryNeverLeaveTheirFolder() throws Exception {
        byte[] zip = zip("../../escaped.txt", "x", "/abs/evil.txt", "x", "ok/inner.txt", "fine", "a/../../up.txt", "x");

        List<Workspace.Entry> out = ws.put(USER, SESSION, "pack.zip", zip);

        assertThat(out).extracting(Workspace.Entry::name).contains("pack.zip", "pack/ok/inner.txt");
        assertThat(root.resolve("ws/escaped.txt")).doesNotExist();
        assertThat(session().resolve("escaped.txt")).doesNotExist();
        assertThat(session().resolve("up.txt")).doesNotExist();
        assertThat(Path.of("/abs/evil.txt")).doesNotExist();
        assertThat(ws.list(USER, SESSION)).extracting(Workspace.Entry::name).allMatch(n -> n.equals("pack.zip") || n.startsWith("pack/"));
    }

    @Test
    void aZipBombStopsAtTheTotalCap_andNothingBeyondItIsWritten() throws Exception {
        // 항목 하나가 파일 상한(4MB) 안이어도 합이 합계 상한을 넘으면 거기서 멈춘다 — 압축은 몇 KB 라 업로드 상한을 지난다.
        ws = SessionWorkspaceService.at(root.resolve("ws"), 8 * 1024 * 1024, 7);
        long cap = 50L * 1024 * 1024;
        ws.attachmentCaps(new AttachmentCaps.Fixed(0, 0, 0, 0, cap, 0));
        byte[] chunk = new byte[7 * 1024 * 1024];
        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bomb)) {
            for (int i = 0; i < 10; i++) {
                z.putNextEntry(new ZipEntry("part" + i + ".bin"));
                z.write(chunk);
                z.closeEntry();
            }
        }
        assertThat(bomb.size()).as("압축된 크기는 작다").isLessThan(1024 * 1024);

        List<Workspace.Entry> out = ws.put(USER, SESSION, "bomb.zip", bomb.toByteArray());

        long unpacked = out.stream().filter(e -> !e.name().equals("bomb.zip")).mapToLong(Workspace.Entry::sizeBytes).sum();
        assertThat(unpacked).isLessThanOrEqualTo(cap);
        assertThat(out.size() - 1).isLessThan(10);
    }

    @Test
    void withNoCapAZipIsUnpackedWholeUnlessTheDiskHasNoRoom_andThenNothingOfItStays() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bytes)) {
            for (int i = 0; i < 210; i++) {
                z.putNextEntry(new ZipEntry("small" + i + ".txt"));
                z.closeEntry();
            }
            z.putNextEntry(new ZipEntry("big.bin"));
            byte[] chunk = new byte[1024 * 1024];
            for (int i = 0; i < 60; i++) {
                z.write(chunk);
            }
            z.closeEntry();
        }
        // 파일 하나의 메모리 상한(1MB)도 디스크로 푸는 파일에는 걸리지 않는다.
        ws = SessionWorkspaceService.at(root.resolve("roomy"), 1024 * 1024, 7);
        ws.attachmentCaps(AttachmentCaps.NONE);
        List<Workspace.Entry> out = ws.put(USER, SESSION, "all.zip", bytes.toByteArray());
        assertThat(out).hasSize(212);
        assertThat(out).filteredOn(e -> e.name().equals("all/big.bin")).extracting(Workspace.Entry::sizeBytes)
                .containsExactly(60L * 1024 * 1024);
        assertThat(ws.partlyUnpacked(USER, SESSION)).isEmpty();

        SessionWorkspaceService full = SessionWorkspaceService.withRoom(root.resolve("full"), 1024, dir -> 50L * 1024 * 1024);
        assertThatThrownBy(() -> full.put(USER, SESSION, "all.zip", bytes.toByteArray())).isInstanceOf(NoRoomException.class);
        assertThat(full.list(USER, SESSION)).isEmpty();
    }

    @Test
    void aNameWithDotDotOrNothingIsRefusedForOutputs() {
        assertThatThrownBy(() -> SessionWorkspaceService.outputPath("a/../b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SessionWorkspaceService.outputPath("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThat(SessionWorkspaceService.outputPath("outputs/a\\b/c.js")).isEqualTo("a/b/c.js");
        assertThatThrownBy(() -> ws.write(USER, SESSION, "../x.txt", new byte[0])).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void chipsAreOnlyWhatThisWorkflowMadeOrChanged() throws Exception {
        ws.write(USER, SESSION, "old.md", "kept".getBytes(StandardCharsets.UTF_8));
        ws.write(USER, SESSION, "redo.md", "v1".getBytes(StandardCharsets.UTF_8));
        backdate("outputs/redo.md");
        ws.put(USER, SESSION, "upload.csv", "a\n".getBytes(StandardCharsets.UTF_8));
        List<Workspace.Entry> before = ws.list(USER, SESSION);

        ws.write(USER, SESSION, "new.json", "{}".getBytes(StandardCharsets.UTF_8));
        ws.write(USER, SESSION, "redo.md", "v1".getBytes(StandardCharsets.UTF_8));

        assertThat(Workspace.madeSince(before, ws.list(USER, SESSION))).extracting(Workspace.Entry::name)
                .containsExactly("outputs/new.json", "outputs/redo.md");
    }

    @Test
    void aChipServesOnlyTheFileItPointedAt() throws Exception {
        Workspace.Entry first = ws.write(USER, SESSION, "result.csv", "v1".getBytes(StandardCharsets.UTF_8));
        long size = first.sizeBytes();
        long at = first.modifiedAt().toEpochMilli();

        assertThat(ws.resolveExact(USER, SESSION, "outputs/result.csv", size, at)).isPresent();
        assertThat(ws.resolveExact("other", SESSION, "outputs/result.csv", size, at)).as("남의 사람").isEmpty();
        assertThat(ws.resolveExact(USER, "s-2", "outputs/result.csv", size, at)).as("다른 session").isEmpty();

        backdate("outputs/result.csv");
        ws.write(USER, SESSION, "result.csv", "v2-longer".getBytes(StandardCharsets.UTF_8));

        assertThat(ws.resolveExact(USER, SESSION, "outputs/result.csv", size, at)).as("다시 쓴 뒤의 옛 칩").isEmpty();
    }

    @Test
    void failureReasonMasksTheWorkspacePathInAnyMessage() {
        Path file = session().resolve("outputs/x.csv");

        assertThat(ws.failureReason(new IllegalStateException("Can't open the specified file: '" + file + "'")))
                .isEqualTo("Can't open the specified file: '(workspace)'");
        assertThat(ws.failureReason(new IOException("Invalid header signature"))).isEqualTo("Invalid header signature");
    }

    private void backdate(String rel) throws IOException {
        Files.setLastModifiedTime(session().resolve(rel),
                FileTime.from(Instant.now().minusSeconds(60)));
    }

    private static byte[] zip(String... namesAndBodies) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            for (int i = 0; i < namesAndBodies.length; i += 2) {
                z.putNextEntry(new ZipEntry(namesAndBodies[i]));
                z.write(namesAndBodies[i + 1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
