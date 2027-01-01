package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.text.Normalizer;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Purpose: boundary — 올린 사람이 준 이름과 zip 안의 이름은 신뢰하지 않는다. 작업 공간이 지키는 것은 이름 하나다:
 *          session 디렉토리 밖을 가리키는 이름은 쓰이지도 읽히지도 않고, 상한을 넘는 zip 은 거기서 멈춘다.
 *          그리고 수명은 session 이 아니라 활동이다 — 마지막 활동 뒤 보존 기간이 지난 디렉토리만 지운다.
 *          링크는 따라가지 않는다 — agent 샌드박스의 명령이 같은 디렉토리에 남긴 링크가 이 JVM 의 파일을 내주지 않게,
 *          그리고 이 JVM 의 쓰기가 링크 끝(거처 밖)에 닿지 않게.
 *
 * Rule: TUI-C8
 */
class SessionWorkspaceServiceTest {

    @TempDir
    Path root;

    private SessionWorkspaceService service() {
        return SessionWorkspaceService.at(root, 1024 * 1024, 7);
    }

    @Test
    void sanitizedNamesKeepOnlyTheLastSegment() {
        assertThat(SessionWorkspaceService.sanitizeName("../../etc/passwd")).isEqualTo("passwd");
        assertThat(SessionWorkspaceService.sanitizeName("C:\\Users\\me\\codes.xlsx")).isEqualTo("codes.xlsx");
        assertThat(SessionWorkspaceService.sanitizeName(".env")).isEqualTo("_.env");
        assertThat(SessionWorkspaceService.sanitizeName("a\u0000b.txt")).isEqualTo("ab.txt");
        assertThat(SessionWorkspaceService.sanitizeName("   ")).isEqualTo("file");
    }

    @Test
    void putListResolve_andNamesOutsideTheSessionAreNotFound() throws Exception {
        SessionWorkspaceService ws = service();

        List<SessionWorkspaceService.Entry> put = ws.put("op", "s-1", "codes.csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));
        List<SessionWorkspaceService.Entry> again = ws.put("op", "s-1", "codes.csv", "x".getBytes(StandardCharsets.UTF_8));

        assertThat(put).singleElement().satisfies(e -> {
            assertThat(e.name()).isEqualTo("codes.csv");
            assertThat(e.kind()).isEqualTo(WorkspaceFileKinds.Kind.TABLE);
        });
        assertThat(again.get(0).name()).as("같은 이름은 덮지 않고 비켜 둔다").isEqualTo("codes (2).csv");
        assertThat(ws.list("op", "s-1")).extracting(SessionWorkspaceService.Entry::name)
                .containsExactly("codes (2).csv", "codes.csv");
        assertThat(ws.resolve("op", "s-1", "codes.csv")).isPresent();
        assertThat(ws.resolve("op", "s-1", "../s-2/codes.csv")).isEmpty();
        assertThat(ws.resolve("op", "s-1", "/etc/passwd")).isEmpty();
        assertThat(ws.resolve("op", "s-2", "codes.csv")).as("다른 session 의 파일은 없다").isEmpty();
        assertThat(ws.list("op", "s-9")).isEmpty();
    }

    @Test
    void fileOverTheLimitIsRefused() {
        SessionWorkspaceService ws = SessionWorkspaceService.at(root, 10, 7);

        assertThatThrownBy(() -> ws.put("op", "s-1", "big.txt", new byte[11]))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too large");
    }

    @Test
    void aDeepZipEntryIsListed() throws Exception {
        SessionWorkspaceService ws = service();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("data/2024/Q1/east/sales.csv"));
            zip.write("region,amt\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        ws.put("op", "s-deep", "data.zip", bytes.toByteArray());

        assertThat(ws.list("op", "s-deep")).extracting(SessionWorkspaceService.Entry::name)
                .contains("data/data/2024/Q1/east/sales.csv");
    }

    @Test
    void zipIsUnpackedUnderItsOwnFolder_andEscapingEntriesAreSkipped() throws Exception {
        SessionWorkspaceService ws = service();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("gold/cases.csv"));
            zip.write("q,sql\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("../../escape.txt"));
            zip.write("x".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("dir/"));
            zip.closeEntry();
        }

        List<SessionWorkspaceService.Entry> stored = ws.put("op", "s-1", "bundle.zip", bytes.toByteArray());

        assertThat(stored).extracting(SessionWorkspaceService.Entry::name)
                .containsExactly("bundle.zip", "bundle/gold/cases.csv");
        assertThat(ws.resolve("op", "s-1", "bundle/gold/cases.csv")).isPresent();
        try (var walk = Files.walk(root)) {
            assertThat(walk.map(p -> p.getFileName().toString())).doesNotContain("escape.txt");
        }
    }

    @Test
    void aZipNamedAfterTheOutputFolderOrATakenNameUnpacksIntoAFolderMovedAside() throws Exception {
        SessionWorkspaceService ws = service();
        ws.write("op", "s-out", "report.csv", "agent".getBytes(StandardCharsets.UTF_8));
        ws.put("op", "s-out", "bundle", "upload".getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("report.csv"));
            zip.write("uploaded".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        List<SessionWorkspaceService.Entry> outputs = ws.put("op", "s-out", "outputs.zip", bytes.toByteArray());
        List<SessionWorkspaceService.Entry> bundle = ws.put("op", "s-out", "bundle.zip", bytes.toByteArray());

        assertThat(outputs).extracting(SessionWorkspaceService.Entry::name)
                .as("올린 원본은 agent 의 쓰기 자리에 풀리지 않는다").containsExactly("outputs.zip", "outputs (2)/report.csv");
        assertThat(bundle).extracting(SessionWorkspaceService.Entry::name)
                .containsExactly("bundle.zip", "bundle (2)/report.csv");
        assertThat(Files.readString(ws.resolve("op", "s-out", "outputs/report.csv").orElseThrow())).isEqualTo("agent");
        assertThat(Files.readString(ws.resolve("op", "s-out", "bundle").orElseThrow())).isEqualTo("upload");
    }

    @Test
    void overLimitEntriesStillCountTowardTheZipTotal_soExtractionStopsThere() throws Exception {
        SessionWorkspaceService ws = service();
        ws.attachmentCaps(new AttachmentCaps.Fixed(1024 * 1024, 0, 0, 0, 50L * 1024 * 1024, 0));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] zeros = new byte[1024 * 1024];
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("first.txt"));
            zip.write("a".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            // 항목 상한(1MB)을 넘어 버려지는 항목들 — 합계는 50MB 를 넘는다.
            for (String name : List.of("big1.bin", "big2.bin")) {
                zip.putNextEntry(new ZipEntry(name));
                for (int i = 0; i < 30; i++) zip.write(zeros);
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("late.txt"));
            zip.write("b".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        List<SessionWorkspaceService.Entry> stored = ws.put("op", "s-bomb", "bomb.zip", bytes.toByteArray());

        assertThat(stored).extracting(SessionWorkspaceService.Entry::name)
                .contains("bomb/first.txt")
                .doesNotContain("bomb/big1.bin", "bomb/big2.bin", "bomb/late.txt");
    }

    // incident: UTF-8 플래그 없는 MS949 이름의 zip 을 올리면 MALFORMED 로 put 이 던져 zip 만 디스크에 남고 "저장 안 됨"으로 보고됐다.
    @Test
    void zipWithMs949EntryNamesIsUnpackedWithKoreanNames() throws Exception {
        SessionWorkspaceService ws = service();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, Charset.forName("MS949"))) {
            zip.putNextEntry(new ZipEntry("readme.txt"));
            zip.write("r".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("자료/매출.csv"));
            zip.write("a,b\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        List<SessionWorkspaceService.Entry> stored = ws.put("op", "s-ko", "묶음.zip", bytes.toByteArray());

        assertThat(stored).extracting(SessionWorkspaceService.Entry::name)
                .containsExactlyInAnyOrder("묶음.zip", "묶음/readme.txt", "묶음/자료/매출.csv");
        assertThat(ws.resolve("op", "s-ko", "묶음/자료/매출.csv")).isPresent();
    }

    @Test
    void aZipThatIsLockedOrCutShortIsRefusedAndNothingOfItStays() throws Exception {
        SessionWorkspaceService ws = service();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("a.csv"));
            zip.write("a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        byte[] locked = bytes.toByteArray();
        locked[6] |= 1; // the flag of an entry encrypted with a password
        byte[] cut = Arrays.copyOf(bytes.toByteArray(), 38);

        for (byte[] bad : List.of(locked, cut, "7z..".getBytes(StandardCharsets.UTF_8))) {
            assertThatThrownBy(() -> ws.put("op", "s-bad", "bad.zip", bad))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("bad.zip");
        }

        assertThat(ws.list("op", "s-bad")).isEmpty();
    }

    @Test
    void takingDownAZipTakesTheFolderItWasUnpackedInto_notTheOneThatHasItsName() throws Exception {
        SessionWorkspaceService ws = service();
        ws.attachmentCaps(new AttachmentCaps.Fixed(0, 0, 0, 3, 0, 0));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (int i = 0; i <= 3; i++) {
                zip.putNextEntry(new ZipEntry("f" + i + ".txt"));
                zip.closeEntry();
            }
        }
        ws.put("op", "s-two", "b", "upload".getBytes(StandardCharsets.UTF_8));
        ws.put("op", "s-two", "b.zip", bytes.toByteArray());
        assertThat(ws.resolve("op", "s-two", "b (2)/f0.txt")).isPresent();
        assertThat(ws.partlyUnpacked("op", "s-two")).containsExactly("b.zip");

        assertThat(ws.deleteUpload("op", "s-two", "b.zip")).isTrue();

        assertThat(ws.list("op", "s-two")).extracting(SessionWorkspaceService.Entry::name).containsExactly("b");
        assertThat(ws.partlyUnpacked("op", "s-two")).isEmpty();
    }

    @Test
    void sweepRemovesOnlySessionsIdleLongerThanRetention() throws Exception {
        SessionWorkspaceService ws = service();
        ws.put("op", "old", "a.txt", "a".getBytes(StandardCharsets.UTF_8));
        ws.put("op", "fresh", "b.txt", "b".getBytes(StandardCharsets.UTF_8));
        Path oldTouch = root.resolve("op").resolve("old").resolve(".touched");
        Files.setLastModifiedTime(oldTouch, FileTime.from(Instant.now().minus(8, ChronoUnit.DAYS)));

        ws.sweepExpired();

        assertThat(ws.list("op", "old")).isEmpty();
        assertThat(ws.list("op", "fresh")).hasSize(1);
    }

    /** Rule: CFL-I6 */
    @Test
    void zeroKeepsEveryFileAndAChangedPeriodAppliesAtTheNextSweep() throws Exception {
        AtomicInteger days = new AtomicInteger(0);
        SessionWorkspaceService ws = SessionWorkspaceService.at(root, 1024 * 1024, days::get);
        ws.put("op", "old", "a.txt", "a".getBytes(StandardCharsets.UTF_8));
        Path touched = root.resolve("op").resolve("old").resolve(".touched");
        FileTime longAgo = FileTime.from(Instant.now().minus(400, ChronoUnit.DAYS));
        Files.setLastModifiedTime(touched, longAgo);

        ws.sweepExpired();
        assertThat(root.resolve("op").resolve("old").resolve("a.txt")).as("0 deletes nothing").exists();

        days.set(500);
        ws.sweepExpired();
        assertThat(root.resolve("op").resolve("old").resolve("a.txt")).exists();

        days.set(90);
        ws.sweepExpired();
        assertThat(root.resolve("op").resolve("old")).doesNotExist();
    }

    @Test
    void aSessionThatCannotBeSweptDoesNotStopTheSweepOfTheOthers() throws Exception {
        SessionWorkspaceService ws = service();
        ws.put("op", "locked", "a.txt", "a".getBytes(StandardCharsets.UTF_8));
        ws.put("op", "old", "b.txt", "b".getBytes(StandardCharsets.UTF_8));
        ws.put("other", "old", "c.txt", "c".getBytes(StandardCharsets.UTF_8));
        for (Path session : List.of(root.resolve("op").resolve("locked"), root.resolve("op").resolve("old"),
                root.resolve("other").resolve("old"))) {
            Files.setLastModifiedTime(session.resolve(".touched"), FileTime.from(Instant.now().minus(8, ChronoUnit.DAYS)));
        }
        // 샌드박스 계정이 소유해 이 JVM 이 열 수 없는 하위 디렉토리 — 그 session 을 지우는 walk 가 실패한다.
        Path unreadable = Files.createDirectory(root.resolve("op").resolve("locked").resolve("outputs-locked"));
        Files.setPosixFilePermissions(unreadable, Set.of());
        try {
            assumeFalse(Files.isReadable(unreadable), "the process ignores folder permissions (root)");

            ws.sweepExpired();

            assertThat(root.resolve("op").resolve("old")).doesNotExist();
            assertThat(root.resolve("other").resolve("old")).doesNotExist();
        } finally {
            Files.setPosixFilePermissions(unreadable, Set.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        }
    }

    @Test
    void linksAreNeitherListedNorOpened_evenWhenTheSessionFolderItselfIsALink() throws Exception {
        SessionWorkspaceService ws = service();
        ws.write("op", "s-1", "real.txt", "ok".getBytes(StandardCharsets.UTF_8));
        Path outside = Files.createTempDirectory("outside");
        Path secret = Files.writeString(outside.resolve("secret.txt"), "secret");
        Path outputs = root.resolve("op").resolve("s-1").resolve("outputs");
        Files.createSymbolicLink(outputs.resolve("leak.txt"), secret);
        Files.createDirectories(outside.resolve("fake-session").resolve("outputs"));
        Files.writeString(outside.resolve("fake-session").resolve("outputs").resolve("x.txt"), "outside");
        Files.createSymbolicLink(root.resolve("op").resolve("s-2"), outside.resolve("fake-session"));

        assertThat(ws.list("op", "s-1")).extracting(SessionWorkspaceService.Entry::name).containsExactly("outputs/real.txt");
        assertThat(ws.resolve("op", "s-1", "outputs/leak.txt")).isEmpty();
        assertThat(ws.list("op", "s-2")).isEmpty();
        assertThat(ws.resolve("op", "s-2", "outputs/x.txt")).isEmpty();
    }

    @Test
    void aLinkIntoAnotherSessionInsideTheWorkspaceOpensNothing() throws Exception {
        SessionWorkspaceService ws = service();
        ws.write("op", "s-1", "real.txt", "ok".getBytes(StandardCharsets.UTF_8));
        ws.write("other", "s-x", "secret.txt", "secret".getBytes(StandardCharsets.UTF_8));
        Path otherOutputs = root.resolve("other").resolve("s-x").resolve("outputs");
        // 샌드박스 명령은 남의 폴더를 열 권한 없이도 그곳을 가리키는 링크를 만들 수 있다 — 따라가는 쪽은 이 JVM 이다.
        Files.createSymbolicLink(root.resolve("op").resolve("s-1").resolve("outputs").resolve("lnk"),
                Path.of("..", "..", "..", "other", "s-x", "outputs"));
        Files.createSymbolicLink(root.resolve("op").resolve("s-2"), root.resolve("other").resolve("s-x"));

        assertThat(ws.resolve("op", "s-1", "outputs/lnk/secret.txt")).isEmpty();
        assertThat(ws.delete("op", "s-1", "lnk/secret.txt")).isFalse();
        assertThatThrownBy(() -> ws.move("op", "s-1", "lnk/secret.txt", "taken.txt"))
                .isInstanceOf(IOException.class);
        assertThat(ws.resolve("op", "s-2", "outputs/secret.txt")).isEmpty();

        assertThat(otherOutputs.resolve("secret.txt")).hasContent("secret");
        assertThat(ws.resolve("other", "s-x", "outputs/secret.txt")).isPresent();
    }

    @Test
    void writesNeverFollowALinkOutOfTheWorkspace() throws Exception {
        SessionWorkspaceService ws = service();
        ws.write("op", "s-1", "real.txt", "ok".getBytes(StandardCharsets.UTF_8));
        Path outside = Files.createTempDirectory("outside");
        Path victim = Files.writeString(outside.resolve("victim.txt"), "untouched");
        Path session = root.resolve("op").resolve("s-1");
        Path outputs = session.resolve("outputs");
        // 샌드박스 명령이 할 수 있는 일: 산출물 파일을 링크로, outputs 폴더를 링크로, session 폴더를 링크로 바꿔친다.
        Files.createSymbolicLink(outputs.resolve("report.txt"), victim);

        assertThatThrownBy(() -> ws.write("op", "s-1", "report.txt", "pwned".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IOException.class);

        Files.delete(outputs.resolve("report.txt"));
        Files.delete(outputs.resolve("real.txt"));
        Files.delete(outputs);
        Files.createSymbolicLink(outputs, outside);
        assertThatThrownBy(() -> ws.write("op", "s-1", "victim.txt", "pwned".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IOException.class);

        Files.createSymbolicLink(root.resolve("op").resolve("s-2"), outside);
        assertThatThrownBy(() -> ws.put("op", "s-2", "upload.txt", "pwned".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IOException.class);

        assertThat(Files.readString(victim)).isEqualTo("untouched");
        assertThat(outside.resolve("upload.txt")).doesNotExist();
    }

    @Test
    void putIfNewNeverReadsThroughALink() throws Exception {
        SessionWorkspaceService ws = service();
        byte[] body = "same".getBytes(StandardCharsets.UTF_8);
        ws.put("op", "s-1", "other.txt", new byte[] {1});
        Path outside = Files.createTempDirectory("outside");
        Path secret = Files.write(outside.resolve("secret.txt"), body);
        // 링크 끝의 내용이 올린 파일과 같아도 "이미 있다" 로 읽히면 안 된다 — 같다는 답이 곧 거처 밖 파일을 읽은 결과다.
        Files.createSymbolicLink(root.resolve("op").resolve("s-1").resolve("note (2).txt"), secret);

        assertThat(ws.putIfNew("op", "s-1", "note.txt", body)).as("링크는 같은 파일로 치지 않는다").hasSize(1);

        Path fake = Files.createDirectories(outside.resolve("fake-session"));
        Files.write(fake.resolve("note.txt"), body);
        Files.createSymbolicLink(root.resolve("op").resolve("s-2"), fake);
        assertThatThrownBy(() -> ws.putIfNew("op", "s-2", "note.txt", body)).isInstanceOf(IOException.class);
    }

    @Test
    void theUserFolderIsCreatedClosedToOthers() throws Exception {
        SessionWorkspaceService ws = service();
        ws.put("op", "s-1", "a.csv", new byte[] {1});

        Set<PosixFilePermission> perms = Files.getPosixFilePermissions(root.resolve("op"));
        assertThat(perms).doesNotContain(PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE,
                PosixFilePermission.OTHERS_EXECUTE);
    }

    @Test
    void aFileStillBeingReceivedIsClosedToOthers() throws Exception {
        Path received = service().receive(new ByteArrayInputStream(new byte[] {1}), 0);

        assertThat(Files.getPosixFilePermissions(received.getParent())).containsExactlyInAnyOrder(
                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE);
    }

    @Test
    void idsThatFoldToTheSameSafeNameStillGetTheirOwnFolder() throws Exception {
        SessionWorkspaceService ws = service();
        byte[] body = {1};

        ws.put("a+b@x.com", "s-1", "plus.txt", body);
        ws.put("a_b@x.com", "s-1", "under.txt", body);
        ws.put("김철수", "s-1", "kim.txt", body);
        ws.put("이영희", "s-1", "lee.txt", body);

        assertThat(Files.isDirectory(root.resolve("a_b@x.com").resolve("s-1"))).as("이미 안전한 id 는 그대로").isTrue();
        assertThat(ws.list("a+b@x.com", "s-1")).extracting(SessionWorkspaceService.Entry::name).containsExactly("plus.txt");
        assertThat(ws.list("a_b@x.com", "s-1")).extracting(SessionWorkspaceService.Entry::name).containsExactly("under.txt");
        assertThat(ws.list("김철수", "s-1")).extracting(SessionWorkspaceService.Entry::name).containsExactly("kim.txt");
        assertThat(ws.list("이영희", "s-1")).extracting(SessionWorkspaceService.Entry::name).containsExactly("lee.txt");
    }

    /** incident 2026-11-11: 분해형(NFD)으로 올린 한글 파일명을 ListFiles 는 보여 주는데 ReadFile 이 못 찾았다. */
    @Test
    void koreanNamesAreStoredAndListedAsNfc_andOpenByEitherForm() throws Exception {
        SessionWorkspaceService ws = service();
        String nfc = "한글 테스트 문서.pdf";
        String nfd = Normalizer.normalize(nfc, Normalizer.Form.NFD);
        byte[] body = "pdf".getBytes(StandardCharsets.UTF_8);

        ws.put("op", "s-1", nfd, body);

        assertThat(ws.list("op", "s-1")).extracting(SessionWorkspaceService.Entry::name).containsExactly(nfc);
        assertThat(ws.resolve("op", "s-1", nfc)).isPresent();
        assertThat(ws.resolve("op", "s-1", nfd)).isPresent();
        assertThat(ws.putIfNew("op", "s-1", nfc, body)).as("같은 파일을 정규형만 바꿔 다시 올려도 쌓이지 않는다").isEmpty();
    }

    /** incident 2026-11-11: 고치기 전에 NFD 로 저장된 파일도 모델이 돌려준 NFC 이름으로 열려야 한다. */
    @Test
    void aFileAlreadyOnDiskAsNfdIsOpenedByItsNfcName() throws Exception {
        SessionWorkspaceService ws = service();
        String nfc = "한글 테스트 문서.pdf";
        Path dir = Files.createDirectories(root.resolve("op").resolve("s-1"));
        Files.write(dir.resolve(Normalizer.normalize(nfc, Normalizer.Form.NFD)), new byte[] {1});

        assertThat(ws.resolve("op", "s-1", nfc)).isPresent();
        assertThat(ws.entry("op", "s-1", nfc)).get().extracting(SessionWorkspaceService.Entry::name).isEqualTo(nfc);
        assertThat(ws.resolve("op", "s-1", "다른 문서.pdf")).isEmpty();
    }
}
