package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * invariant — a result file gives up its place only to a newer one of the same session, and only while it still is as that
 * session's copy left it; whatever else stands there is never overwritten, and no version is lost.
 *
 * Rule: SBS-I6
 */
class BroughtResultsTest {

    private static final String ADA = "ada1";
    private static final String CHAT = "chat";

    @TempDir
    Path root;
    private SessionWorkspaceService files;
    private BroughtResults results;

    @BeforeEach
    void open() {
        files = SessionWorkspaceService.at(root, 100, 7);
        results = new BroughtResults(files);
    }

    @Test
    void anotherSessionsFileOfTheSameNameStays_andEachKeepsItsOwnPlace() throws Exception {
        assertThat(bring("s1", "note.md", "a1")).isEqualTo("outputs/Work/note.md");
        assertThat(bring("s2", "note.md", "b1")).isEqualTo("outputs/Work/note (2).md");
        assertThat(bring("s1", "note.md", "a2")).isEqualTo("outputs/Work/note.md");
        assertThat(bring("s2", "note.md", "b2")).isEqualTo("outputs/Work/note (2).md");

        assertThat(all()).isEqualTo(Map.of("outputs/Work/note.md", "a2", "outputs/Work/note (2).md", "b2",
                "outputs/Work/earlier versions/note (1).md", "a1",
                "outputs/Work/earlier versions/note (2) (1).md", "b1"));
    }

    @Test
    void aFileChangedHereOrOfUnknownOriginIsNotTouched_andTheNextVersionsShareOnePlaceBesideIt() throws Exception {
        bring("s1", "note.md", "v1");
        files.write(ADA, CHAT, "Work/note.md", "edited here".getBytes(StandardCharsets.UTF_8));
        files.write(ADA, CHAT, "Work/old.md", "from before".getBytes(StandardCharsets.UTF_8));

        assertThat(bring("s1", "note.md", "v2")).isEqualTo("outputs/Work/note (2).md");
        assertThat(bring("s1", "note.md", "v3")).isEqualTo("outputs/Work/note (2).md");
        assertThat(bring("s1", "old.md", "new")).isEqualTo("outputs/Work/old (2).md");

        assertThat(all()).containsEntry("outputs/Work/note.md", "edited here").containsEntry("outputs/Work/note (2).md", "v3")
                .containsEntry("outputs/Work/old.md", "from before").containsValue("v2");
    }

    @Test
    void theSameContentAgainAddsNothing_andAFileOfTheSameContentIsNotTakenOver() throws Exception {
        files.write(ADA, CHAT, "Work/theirs.md", "same".getBytes(StandardCharsets.UTF_8));
        assertThat(bring("s1", "theirs.md", "same")).isEqualTo("outputs/Work/theirs.md");
        assertThat(bring("s1", "theirs.md", "other")).isEqualTo("outputs/Work/theirs (2).md");
        bring("s1", "note.md", "v1");
        bring("s1", "note.md", "v1");

        assertThat(all()).isEqualTo(Map.of("outputs/Work/theirs.md", "same", "outputs/Work/theirs (2).md", "other",
                "outputs/Work/note.md", "v1"));
    }

    @Test
    void aFileMovedAwayHereComesBackAtItsName_andARenamedSessionKeepsItsPlace_foldersIncluded() throws Exception {
        bring("s1", "page/index.html", "v1");
        assertThat(results.bring(ADA, CHAT, "s1", "Renamed", "page/index.html", FileBody.of(bytes("v2"))))
                .isEqualTo("outputs/Work/page/index.html");
        assertThat(all()).containsEntry("outputs/Work/earlier versions/page/index (1).html", "v1");

        files.move(ADA, CHAT, "Work/page/index.html", "kept/index.html");
        assertThat(bring("s1", "page/index.html", "v3")).isEqualTo("outputs/Work/page/index.html");
        assertThat(all()).containsEntry("outputs/kept/index.html", "v2");
    }

    @Test
    void aFileOverTheLimitChangesNothing() throws Exception {
        bring("s1", "note.md", "v1");
        assertThatThrownBy(() -> bring("s1", "note.md", "x".repeat(101))).isInstanceOf(IllegalArgumentException.class);
        assertThat(all()).isEqualTo(Map.of("outputs/Work/note.md", "v1"));
    }

    private String bring(String session, String name, String text) throws IOException {
        return results.bring(ADA, CHAT, session, "Work", name, FileBody.of(bytes(text)));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private Map<String, String> all() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (Workspace.Entry e : files.list(ADA, CHAT)) {
            out.put(e.name(), Files.readString(files.resolve(ADA, CHAT, e.name()).orElseThrow()));
        }
        return out;
    }
}
