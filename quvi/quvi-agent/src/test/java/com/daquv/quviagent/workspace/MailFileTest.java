package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.apache.poi.poifs.filesystem.DirectoryEntry;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.workspace.MailFile.Header;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * boundary — a saved mail says who wrote what to whom and what came with it, the same for both formats; its page runs no script of the
 * sender's and shows no picture from outside the mail; and what came with it can be read as any attachment is.
 *
 * Rule: CNM-I27, SBX-I22
 */
class MailFileTest {

    @TempDir
    Path dir;

    private static String base64(String text, String charset) {
        return Base64.getEncoder().encodeToString(text.getBytes(Charset.forName(charset)));
    }

    private static byte[] eml() {
        String inside = "From: c@example.com\r\nSubject: inside\r\n\r\nnested body";
        return ("From: =?euc-kr?B?" + base64("김하나", "MS949") + "?= <a@example.com>\r\nTo: b@example.com\r\nSubject: 분기 매출\r\n"
                + "Date: Mon, 28 Dec 2026 09:00:00 +0900\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=B\r\n\r\n"
                + "--B\r\nContent-Type: text/html; charset=ks_c_5601-1987\r\nContent-Transfer-Encoding: base64\r\n\r\n"
                + base64("<p>표를 <b>보냅니다</b></p><img src='cid:logo'><img src='https://example.com/t.gif'><script>steal()</script>"
                        + "<a onclick='x()'>x</a>", "MS949")
                + "\r\n--B\r\nContent-Type: image/png\r\nContent-ID: <logo>\r\nContent-Transfer-Encoding: base64\r\n\r\n" + base64("PNG", "UTF-8")
                + "\r\n--B\r\nContent-Type: application/octet-stream; name=\"=?utf-8?B?" + base64("표.csv", "UTF-8") + "?=\"\r\n"
                + "Content-Disposition: attachment\r\nContent-Transfer-Encoding: base64\r\n\r\n" + base64("a,b", "UTF-8")
                + "\r\n--B\r\nContent-Type: text/plain\r\nContent-Disposition: attachment; filename*=utf-8\'\'%EA%B8%80.txt\r\n\r\nnote"
                + "\r\n--B\r\nContent-Type: message/rfc822\r\n\r\n" + inside + "\r\n--B--\r\n").getBytes(Charset.forName("MS949"));
    }

    private static void string(DirectoryEntry in, String id, String text) throws IOException {
        in.createDocument("__substg1.0_" + id + "001F", new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_16LE)));
    }

    private static byte[] msg() throws IOException {
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            DirectoryEntry root = fs.getRoot();
            root.createDocument("__properties_version1.0", new ByteArrayInputStream(new byte[32]));
            string(root, "0037", "분기 매출");
            string(root, "0C1A", "김하나");
            string(root, "0C1F", "a@example.com");
            string(root, "0E04", "b@example.com");
            string(root, "1000", "표를 보냅니다");
            DirectoryEntry attached = root.createDirectory("__attach_version1.0_#00000000");
            attached.createDocument("__properties_version1.0", new ByteArrayInputStream(new byte[8]));
            string(attached, "3707", "표.csv");
            attached.createDocument("__substg1.0_37010102", new ByteArrayInputStream("a,b".getBytes(StandardCharsets.UTF_8)));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            fs.writeFilesystem(out);
            return out.toByteArray();
        }
    }

    /** Outlook 이 하는 대로 메일을 붙인다 — 폴더 하나로, 속성의 머리는 24바이트로, 이름은 제목으로만. */
    private static DirectoryEntry attachMail(DirectoryEntry outer, String subject, String body) throws IOException {
        DirectoryEntry attached = outer.createDirectory("__attach_version1.0_#00000000");
        attached.createDocument("__properties_version1.0", new ByteArrayInputStream(new byte[8]));
        string(attached, "3001", subject);
        DirectoryEntry inside = attached.createDirectory("__substg1.0_3701000D");
        long sent = (Instant.parse("2026-12-28T00:00:00Z").getEpochSecond() + 11_644_473_600L) * 10_000_000L;
        inside.createDocument("__properties_version1.0", new ByteArrayInputStream(ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
                .position(24).putInt(0x00390040).putInt(6).putLong(sent).array()));
        string(inside, "0037", subject);
        string(inside, "1000", body);
        return inside;
    }

    private MailFile read(byte[] bytes) throws IOException {
        Path file = dir.resolve("mail");
        try (OutputStream out = Files.newOutputStream(file)) {
            out.write(bytes);
        }
        return MailFile.read(file);
    }

    @Test
    void bothFormatsSayTheSame() throws IOException {
        for (byte[] bytes : List.of(eml(), msg())) {
            MailFile mail = read(bytes);
            assertThat(mail.headers()).containsEntry(Header.SUBJECT, "분기 매출").containsEntry(Header.FROM, "김하나 <a@example.com>")
                    .containsEntry(Header.TO, "b@example.com");
            assertThat(mail.words()).startsWith("표를 보냅니다");
            assertThat(mail.attached().get(0).name()).isEqualTo("표.csv");
            assertThat(new String(mail.attached().get(0).bytes(), StandardCharsets.UTF_8)).isEqualTo("a,b");
        }
        assertThatThrownBy(() -> read("그냥 글".getBytes(StandardCharsets.UTF_8))).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> read(new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1, 0}))
                .isInstanceOf(IOException.class);
    }

    @Test
    void thePageShowsTheMailsOwnPicture_andRunsNothingOfTheSenders() throws IOException {
        String page = read(eml()).page("ko");

        assertThat(page).contains("보낸 사람: 김하나 &lt;a@example.com&gt;", "표.csv", "data:image/png;base64," + base64("PNG", "UTF-8"))
                .contains("script-src 'none'").doesNotContain("steal()");
        assertThat(page.indexOf("script-src 'none'")).isLessThan(page.indexOf("onclick"));
        assertThat(read(msg()).page("en")).contains("From: 김하나", "표를 보냅니다", "Attached 1: 표.csv");
    }

    @Test
    void aPictureTheBodyDoesNotShowIsNamedWithTheAttachments() throws IOException {
        String head = "From: a@example.com\r\nSubject: x\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=B\r\n\r\n--B\r\n";
        String picture = "\r\n--B\r\nContent-Type: image/jpeg\r\nContent-Disposition: inline; filename=photo.jpg\r\nContent-ID: <p>\r\n"
                + "Content-Transfer-Encoding: base64\r\n\r\n";
        String text = "Content-Type: text/plain\r\n\r\nhello";
        String html = "Content-Type: text/html\r\n\r\n<img src='cid:p'>";
        String small = base64("JPG", "UTF-8");
        String large = Base64.getMimeEncoder().encodeToString(new byte[8 * 1024 * 1024]);

        for (String mail : List.of(head + text + picture + small, head + html + picture + large)) {
            assertThat(read((mail + "\r\n--B--\r\n").getBytes(StandardCharsets.UTF_8)).page("en")).contains("Attached 1: photo.jpg")
                    .doesNotContain("data:image");
        }
        assertThat(read((head + html + picture + small + "\r\n--B--\r\n").getBytes(StandardCharsets.UTF_8)).page("en"))
                .contains("data:image/jpeg").doesNotContain("photo.jpg");
    }

    @Test
    void theAgentReadsTheMailAsText_andWhatCameWithItAsFilesBesideIt() throws IOException {
        SessionWorkspaceService workspace = SessionWorkspaceService.at(dir.resolve("w"), 1 << 20, 7);
        workspace.put("ada", "s1", "m.eml", eml());
        WorkspaceExtracts extracts = new WorkspaceExtracts(new FileTextExtractor());

        assertThat(extracts.sync(workspace, "ada", "s1")).isEmpty();

        assertThat(workspace.list("ada", "s1")).extracting(Workspace.Entry::name).containsExactlyInAnyOrder("m.eml", "m.eml.md",
                "m.eml.표.csv", "m.eml.part-3.png", "m.eml.글.txt", "m.eml.inside.eml", "m.eml.inside.eml.md");
        assertThat(Files.readString(workspace.resolve("ada", "s1", "m.eml.md").orElseThrow())).contains("FROM: 김하나", "표를 보냅니다",
                "ATTACHED: 표.csv -> m.eml.표.csv");
        assertThat(Files.readString(workspace.resolve("ada", "s1", "m.eml.inside.eml.md").orElseThrow())).contains("nested body");
        assertThat(extracts.sync(workspace, "ada", "s1")).isEmpty();

        workspace.deleteUpload("ada", "s1", "m.eml");
        extracts.forgetGone(workspace, "ada", "s1");
        assertThat(workspace.list("ada", "s1")).isEmpty();
    }

    @Test
    void aMailPutInPlaceOfAnotherLeavesNothingOfTheOldOne() throws IOException {
        SessionWorkspaceService workspace = SessionWorkspaceService.at(dir.resolve("w"), 1 << 20, 7);
        workspace.put("ada", "s1", "m.eml",
                carrying("a.eml", carrying("b.eml", "Subject: b\r\n\r\nold b")).getBytes(StandardCharsets.UTF_8));
        WorkspaceExtracts extracts = new WorkspaceExtracts(new FileTextExtractor());
        extracts.sync(workspace, "ada", "s1");
        assertThat(workspace.resolve("ada", "s1", "m.eml.a.eml.b.eml.md")).isPresent();

        // The new mail carries a mail of the same name, without the one that was inside the old.
        workspace.replaceUpload("ada", "s1", "m.eml", FileBody.of(carrying("a.eml", "Subject: a\r\n\r\nnew a").getBytes(StandardCharsets.UTF_8)));
        assertThat(extracts.sync(workspace, "ada", "s1")).isEmpty();
        assertThat(workspace.list("ada", "s1")).extracting(Workspace.Entry::name)
                .containsExactlyInAnyOrder("m.eml", "m.eml.md", "m.eml.a.eml", "m.eml.a.eml.md");
        assertThat(Files.readString(workspace.resolve("ada", "s1", "m.eml.a.eml.md").orElseThrow())).contains("new a");

        workspace.replaceUpload("ada", "s1", "m.eml", FileBody.of("Subject: m\r\n\r\nalone".getBytes(StandardCharsets.UTF_8)));
        assertThat(extracts.sync(workspace, "ada", "s1")).isEmpty();
        assertThat(workspace.list("ada", "s1")).extracting(Workspace.Entry::name).containsExactlyInAnyOrder("m.eml", "m.eml.md");
        assertThat(extracts.made(workspace, "ada", "s1")).containsExactly("m.eml.md");
    }

    private static String carrying(String name, String mail) {
        return "From: a@example.com\r\nSubject: x\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=B\r\n\r\n"
                + "--B\r\nContent-Type: text/plain\r\n\r\nhello\r\n--B\r\nContent-Type: application/octet-stream\r\n"
                + "Content-Disposition: attachment; filename=\"" + name + "\"\r\nContent-Transfer-Encoding: base64\r\n\r\n"
                + base64(mail, "UTF-8") + "\r\n--B--\r\n";
    }

    @Test
    void aMailInsideAnOutlookMailIsOpenedAsAMailOfItsOwn_andSoIsTheOneInsideIt() throws IOException {
        String subject = "전달 ".repeat(60).strip();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            DirectoryEntry root = fs.getRoot();
            root.createDocument("__properties_version1.0", new ByteArrayInputStream(new byte[32]));
            string(root, "0037", "바깥");
            string(root, "1000", "아래 메일을 보세요");
            attachMail(attachMail(root, subject, "안의 글"), "가장 안", "더 안의 글");
            fs.writeFilesystem(out);
        }
        SessionWorkspaceService workspace = SessionWorkspaceService.at(dir.resolve("w"), 1 << 20, 7);
        workspace.put("ada", "s1", "m.msg", out.toByteArray());

        assertThat(new WorkspaceExtracts(new FileTextExtractor()).sync(workspace, "ada", "s1")).isEmpty();

        List<String> names = workspace.list("ada", "s1").stream().map(Workspace.Entry::name).toList();
        String innermost = names.stream().filter(n -> n.endsWith(".가장 안.msg")).findFirst().orElseThrow();
        String inside = innermost.substring(0, innermost.length() - ".가장 안.msg".length());
        assertThat(inside).startsWith("m.msg.전달 전달").endsWith(".msg");
        assertThat(names).containsExactlyInAnyOrder("m.msg", "m.msg.md", inside, inside + ".md", innermost, innermost + ".md");
        assertThat(Files.readString(workspace.resolve("ada", "s1", "m.msg.md").orElseThrow())).contains("아래 메일을 보세요", "-> " + inside);
        String sent = "DATE: " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm XXX")
                .format(Instant.parse("2026-12-28T00:00:00Z").atZone(ZoneId.systemDefault()));
        assertThat(Files.readString(workspace.resolve("ada", "s1", inside + ".md").orElseThrow())).contains("SUBJECT: 전달", sent, "안의 글");
        assertThat(Files.readString(workspace.resolve("ada", "s1", innermost + ".md").orElseThrow())).contains(sent, "더 안의 글");
    }

    /** 2026-12-31 — 붙은 메일의 이름이 파일 이름의 한도를 넘어, 읽히던 바깥 메일까지 읽지 못했다. */
    @Test
    void howeverLongTheNamesAre_theMailItselfIsStillRead() throws IOException {
        String longSubject = "가".repeat(60);

        assertThat(drawn("both-long", "나".repeat(45) + ".msg", longSubject)).hasSize(2);
        assertThat(drawn("four-deep", "m.msg", longSubject, longSubject, longSubject)).hasSize(4);
        assertThat(drawn("emoji", "m.msg", "a" + "\uD83D\uDE00".repeat(100))).hasSize(2);
        assertThat(drawn("half-an-emoji", "m.msg", "a\uD83D")).hasSize(2);
        assertThat(drawn("no-room", "나".repeat(80) + ".msg", longSubject)).singleElement().asString().contains("(not taken out)", "바깥 글");
    }

    /** 뽑은 글들. 뽑지 못한 것이 없어야 한다. */
    private List<String> drawn(String at, String name, String... subjects) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            DirectoryEntry mail = fs.getRoot();
            mail.createDocument("__properties_version1.0", new ByteArrayInputStream(new byte[32]));
            string(mail, "0037", "바깥");
            string(mail, "1000", "바깥 글");
            for (String subject : subjects) {
                mail = attachMail(mail, subject, "안의 글");
            }
            fs.writeFilesystem(out);
        }
        SessionWorkspaceService workspace = SessionWorkspaceService.at(dir.resolve(at), 1 << 20, 7);
        workspace.put("ada", "s1", name, out.toByteArray());
        assertThat(new WorkspaceExtracts(new FileTextExtractor()).sync(workspace, "ada", "s1")).as(at).isEmpty();
        List<String> texts = new ArrayList<>();
        for (Workspace.Entry e : workspace.list("ada", "s1")) {
            if (e.name().endsWith(".md")) {
                texts.add(Files.readString(workspace.resolve("ada", "s1", e.name()).orElseThrow()));
            }
        }
        return texts;
    }
}
