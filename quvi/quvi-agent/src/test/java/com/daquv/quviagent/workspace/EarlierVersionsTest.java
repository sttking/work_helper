package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.workspace.shell.Shell;
import com.daquv.quviagent.workspace.shell.ShellLimits;

/**
 * invariant — 턴이 결과 파일을 고치면 그 턴이 시작할 때의 판이 한 번 남고, 판을 덮어 되돌리면 되돌리기 전의 것도 남는다. 스스로 지우는
 * 것은 없고(수를 정한 배포만 오래된 것부터), 남긴 판은 그 턴의 결과로 서지 않는다. 사람이 이어 저장한 것은 한 번의 고침이고, 사람과
 * 에이전트가 같은 턴에 서로를 덮어도 덮인 쪽이 남는다. 읽은 뒤에 바뀐 파일은 저장되지 않는다.
 *
 * Rule: SBX-I23
 */
class EarlierVersionsTest {

    private static final String ADA = "ada1";
    private static final String CHAT = "chat";

    @TempDir
    Path root;
    private SessionWorkspaceService files;

    @BeforeEach
    void open() {
        files = SessionWorkspaceService.at(root, 1000, 7);
    }

    @Test
    void aTurnKeepsWhatStoodBeforeIt_once_withItsTime_andNoDrafts() throws Exception {
        turn();
        write("plan.docx", "draft");
        write("plan.docx", "v1");
        assertThat(all()).isEqualTo(Map.of("outputs/plan.docx", "v1"));
        Instant written = Instant.parse("2026-01-02T03:04:05Z");
        Files.setLastModifiedTime(at("outputs/plan.docx"), FileTime.from(written));

        turn();
        write("plan.docx", "half done");
        write("plan.docx", "v2");

        assertThat(all()).isEqualTo(Map.of("outputs/plan.docx", "v2", "outputs/earlier versions/plan (1).docx", "v1"));
        assertThat(Files.getLastModifiedTime(at("outputs/earlier versions/plan (1).docx")).toInstant()).isEqualTo(written);
    }

    @Test
    void goingBackIsAChange_soTheOneLeftIsKeptToo_andNumbersTellTheOrder() throws Exception {
        for (String v : List.of("v1", "v2", "v3")) {
            turn();
            write("a/b/plan.md", v);
        }
        turn();
        shell("cp 'outputs/a/earlier versions/b/plan (1).md' outputs/a/b/plan.md");
        assertThat(all()).isEqualTo(Map.of("outputs/a/b/plan.md", "v1", "outputs/a/earlier versions/b/plan (1).md", "v1",
                "outputs/a/earlier versions/b/plan (2).md", "v2", "outputs/a/earlier versions/b/plan (3).md", "v3"));

        turn();
        shell("rm 'outputs/a/earlier versions/b/plan (1).md'; echo v4 > outputs/a/b/plan.md");
        assertThat(all()).doesNotContainKey("outputs/a/earlier versions/b/plan (1).md")
                .containsEntry("outputs/a/earlier versions/b/plan (4).md", "v1");
    }

    @Test
    void everyWayTheShellChangesAFileKeepsIt_andMovingAFinishedDraftOverItDoesToo() throws Exception {
        turn();
        for (String name : List.of("appended.md", "edited.md", "replaced.md", "renamed.md")) {
            write(name, "old\n");
        }

        turn();
        shell("echo more >> outputs/appended.md; sed -i 's/old/new/' outputs/edited.md; echo new > outputs/tmp.md; "
                + "mv outputs/tmp.md outputs/replaced.md; echo again > outputs/replaced.md; "
                + "mv outputs/renamed.md outputs/named.md; echo new > outputs/named.md");

        assertThat(all().keySet()).containsExactly("outputs/appended.md", "outputs/earlier versions/appended (1).md",
                "outputs/earlier versions/edited (1).md", "outputs/earlier versions/named (1).md",
                "outputs/earlier versions/replaced (1).md", "outputs/edited.md", "outputs/named.md", "outputs/replaced.md");
        assertThat(all()).containsEntry("outputs/earlier versions/replaced (1).md", "old\n")
                .containsEntry("outputs/earlier versions/named (1).md", "old\n");
    }

    @Test
    void aPersonSavingAgainAndAgainKeepsOnlyWhatStoodBefore_untilTheNextTurn() throws Exception {
        turn();
        write("board.excalidraw", "agent");
        save("outputs/board.excalidraw", "mine");
        save("outputs/board.excalidraw", "mine, more");
        assertThat(all()).isEqualTo(Map.of("outputs/board.excalidraw", "mine, more",
                "outputs/earlier versions/board (1).excalidraw", "agent"));
        assertThat(files.editedByPerson(ADA, CHAT)).containsExactly("board.excalidraw");

        turn();
        save("outputs/board.excalidraw", "mine, later");
        assertThat(all()).containsEntry("outputs/earlier versions/board (2).excalidraw", "mine, more");
    }

    @Test
    void aPersonAndAnAgentWritingOverEachOtherInOneTurnLoseNothing() throws Exception {
        turn();
        write("board.excalidraw", "agent 1");
        save("outputs/board.excalidraw", "person 1");
        write("board.excalidraw", "agent 2");
        save("outputs/board.excalidraw", "person 2");

        assertThat(all().values()).containsExactlyInAnyOrder("agent 1", "person 1", "agent 2", "person 2");
        write("board.excalidraw", "agent 3");
        assertThat(files.editedByPerson(ADA, CHAT)).isEmpty();
    }

    @Test
    void whatChangedAfterItWasReadIsNotSavedOver_andAnUploadedOriginalStays() throws Exception {
        turn();
        write("board.excalidraw", "v1");
        String read = SessionWorkspaceService.versionOf(at("outputs/board.excalidraw"));
        write("board.excalidraw", "changed by the agent");
        assertThatThrownBy(() -> files.saveEdited(ADA, CHAT, "outputs/board.excalidraw", read, FileBody.of(bytes("mine"))))
                .isInstanceOf(SessionWorkspaceService.ChangedSinceRead.class);

        files.put(ADA, CHAT, "board.excalidraw", bytes("uploaded"));
        assertThat(save("board.excalidraw", "mine")).isEqualTo("outputs/board (2).excalidraw");
        assertThat(all()).isEqualTo(Map.of("board.excalidraw", "uploaded", "outputs/board (2).excalidraw", "mine",
                "outputs/board.excalidraw", "changed by the agent"));
        assertThatThrownBy(() -> files.saveEdited(ADA, CHAT, "../x", "", FileBody.of(bytes("mine"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> files.saveEdited(ADA, CHAT, "outputs/earlier versions/a (1).md", "", FileBody.of(bytes("mine"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void writingTheSameContentKeepsNothing_andALaterChangeInTheTurnStillKeepsIt() throws Exception {
        turn();
        write("plan.md", "v1");
        turn();
        write("plan.md", "v1");
        assertThat(all()).hasSize(1);
        write("plan.md", "v2");
        assertThat(all()).containsEntry("outputs/earlier versions/plan (1).md", "v1");
    }

    @Test
    void versionsAreNotThisTurnsResults_andOnlyResultFilesHaveThem() throws Exception {
        turn();
        write("plan.md", "v1");
        files.writeResult(ADA, CHAT, "page.json", bytes("r1"));
        turn();
        List<Workspace.Entry> before = files.list(ADA, CHAT);
        write("plan.md", "v2!");
        files.writeResult(ADA, CHAT, "page.json", bytes("r2"));
        write("earlier versions/plan (1).md", "v1 noted");

        assertThat(Workspace.madeSince(before, files.list(ADA, CHAT))).extracting(Workspace.Entry::name)
                .containsExactly("outputs/plan.md");
        assertThat(all().keySet()).containsExactly("outputs/earlier versions/plan (1).md", "outputs/plan.md",
                "tool-results/page.json");
    }

    @Test
    void nothingIsRemovedUnlessTheDeploymentSetsANumber() throws Exception {
        for (int i = 1; i <= 30; i++) {
            turn();
            write("plan.md", "v" + i);
        }
        assertThat(all()).hasSize(30);

        files = SessionWorkspaceService.at(root, 1000, () -> 7, 2);
        write("plan.md", "v31");
        assertThat(all().keySet()).containsExactly("outputs/earlier versions/plan (29).md",
                "outputs/earlier versions/plan (30).md", "outputs/plan.md");
    }

    @Test
    void whereAVersionCannotBeKeptTheFileStays_andALongNameIsKeptUnderAShorterOne() throws Exception {
        turn();
        write("x/plan.md", "v1");
        Files.createSymbolicLink(root.resolve(ADA).resolve(CHAT).resolve("outputs/x/earlier versions"), root);
        turn();
        assertThatThrownBy(() -> write("x/plan.md", "v2")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> write("x/plan.md", "v2")).isInstanceOf(IOException.class);
        assertThat(Files.readString(at("outputs/x/plan.md"))).isEqualTo("v1");

        String name = "가".repeat(83) + ".docx";
        write(name, "v1");
        turn();
        write(name, "v2");
        assertThat(all()).containsEntry("outputs/earlier versions/" + "가".repeat(66) + " (1).docx", "v1");
    }

    private void turn() {
        files.turnBegins(ADA, CHAT);
    }

    private void write(String name, String text) throws IOException {
        files.write(ADA, CHAT, name, bytes(text));
    }

    private String save(String name, String text) throws IOException {
        return files.saveEdited(ADA, CHAT, name, SessionWorkspaceService.versionOf(at(name)), FileBody.of(bytes(text))).name();
    }

    private void shell(String script) throws IOException {
        assertThat(new Shell(files.open(ADA, CHAT), new ShellLimits(10_000, 1_000_000, 10_000_000,
                Duration.ofSeconds(10), 1_000_000, 100)).run(script).exitCode()).isZero();
    }

    private Path at(String name) {
        return files.resolve(ADA, CHAT, name).orElseThrow();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private Map<String, String> all() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (Workspace.Entry e : files.list(ADA, CHAT)) {
            out.put(e.name(), Files.readString(at(e.name())));
        }
        return out;
    }
}
