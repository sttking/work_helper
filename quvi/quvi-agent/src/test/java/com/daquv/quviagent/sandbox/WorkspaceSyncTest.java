package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.workspace.BroughtResults;
import com.daquv.quviagent.workspace.FileBody;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — the workspace on the agent's disk and the conversation's volume are kept in step by streams: what changed on
 * the agent's side goes in before a command and nothing goes in when nothing changed; what the container wrote or removed
 * under outputs/ comes back after it and never overwrites a file the agent's side changed meanwhile; after a restart the
 * volume's listing is the starting point and loses nothing the container had written, and a result another session gave
 * again, or one the person saved by hand, is not undone by the version the volume still has.
 *
 * Rule: SBS-I6, SBX-I4, SBX-I5, SBX-I12
 */
class WorkspaceSyncTest {

    @TempDir
    Path root;

    SessionWorkspaceService files;
    FakeVolumeFiles volume = new FakeVolumeFiles();
    WorkspaceSync sync;
    List<NotBrought> notes = new ArrayList<>();

    @BeforeEach
    void setUp() {
        files = SessionWorkspaceService.at(root, 1 << 20, 7);
        sync = new WorkspaceSync(files, volume);
    }

    private void push() throws Exception {
        sync.push("u1", "c1", "box", "vol", "1000:1000", notes);
    }

    private void pull() throws Exception {
        sync.pull("u1", "c1", "box", notes);
    }

    private String local(String name) throws Exception {
        return Files.readString(files.resolve("u1", "c1", name).orElseThrow());
    }

    @Test
    void whatChangedOnTheAgentsSideGoesInOnceAndNothingIsSentWhenNothingChanged() throws Exception {
        files.put("u1", "c1", "in.csv", "a,b".getBytes());
        files.write("u1", "c1", "outputs/note.md", "hi".getBytes());

        push();
        push();

        assertThat(volume.files).containsOnlyKeys("in.csv", "outputs/note.md");
        assertThat(volume.calls.stream().filter("put"::equals)).hasSize(1);

        files.write("u1", "c1", "outputs/note.md", "hi there".getBytes());
        push();

        assertThat(volume.uploaded.get(volume.uploaded.size() - 1)).containsExactly("outputs/note.md");
        assertThat(new String(volume.files.get("outputs/note.md"))).isEqualTo("hi there");
    }

    // A turn is writing outputs/ in the container: only what the person uploaded goes in beside it.
    @Test
    void whileATurnRunsAnUploadGoesInAndNothingElseIsTouched() throws Exception {
        files.put("u1", "c1", "old.csv", "a".getBytes());
        files.write("u1", "c1", "outputs/note.md", "hi".getBytes());
        push();
        volume.containerWrites("outputs/note.md", "the turn's");
        files.write("u1", "c1", "outputs/note.md", "hi there".getBytes());
        files.deleteUpload("u1", "c1", "old.csv");
        files.put("u1", "c1", "shot.png", "png".getBytes());

        sync.push("u1", "c1", "box", "vol", "1000:1000", notes, true);

        assertThat(volume.files).containsOnlyKeys("old.csv", "outputs/note.md", "shot.png");
        assertThat(new String(volume.files.get("outputs/note.md"))).isEqualTo("the turn's");
        push();
        assertThat(volume.files).as("the next turn takes the removal").doesNotContainKey("old.csv");
    }

    @Test
    void aFileDeletedOnTheAgentsSideIsRemovedFromTheVolume() throws Exception {
        files.put("u1", "c1", "in.csv", "a,b".getBytes());
        push();

        files.deleteUpload("u1", "c1", "in.csv");
        push();

        assertThat(volume.files).isEmpty();
        assertThat(volume.removedBy.get(volume.removedBy.size() - 1)).containsExactly("in.csv");
    }

    @Test
    void whatTheContainerWroteComesBackAndWhatItRemovedGoes() throws Exception {
        files.write("u1", "c1", "outputs/keep.txt", "k".getBytes());
        files.write("u1", "c1", "outputs/gone.txt", "g".getBytes());
        push();

        volume.containerWrites("outputs/report/new.txt", "fresh");
        volume.containerRemoves("outputs/gone.txt");
        pull();

        assertThat(local("outputs/report/new.txt")).isEqualTo("fresh");
        assertThat(files.resolve("u1", "c1", "outputs/gone.txt")).isEmpty();
        assertThat(local("outputs/keep.txt")).isEqualTo("k");
        // the next push has nothing to send: what came back is in step
        int puts = (int) volume.calls.stream().filter("put"::equals).count();
        push();
        assertThat(volume.calls.stream().filter("put"::equals)).hasSize(puts);
    }

    // The person saves in the Canvas while a command of the agent's writes the same file: neither is lost, and the agent is told once.
    @Test
    void whatThePersonSavedMeanwhileStandsAndWhatTheContainerWroteIsKeptAndSaid() throws Exception {
        files.write("u1", "c1", "outputs/board.excalidraw", "v1".getBytes());
        push();
        volume.containerWrites("outputs/board.excalidraw", "from container");
        Path standing = files.resolve("u1", "c1", "outputs/board.excalidraw").orElseThrow();
        files.saveEdited("u1", "c1", "outputs/board.excalidraw", SessionWorkspaceService.versionOf(standing),
                FileBody.of("from the person".getBytes()));

        pull();
        pull();

        assertThat(local("outputs/board.excalidraw")).isEqualTo("from the person");
        assertThat(local("outputs/earlier versions/board (1).excalidraw")).isEqualTo("v1");
        assertThat(local("outputs/earlier versions/board (2).excalidraw")).isEqualTo("from container");
        assertThat(notes).extracting(NotBrought::reason).containsExactly(NotBrought.Reason.CHANGED_BY_PERSON);
        push();
        assertThat(new String(volume.files.get("outputs/board.excalidraw"))).isEqualTo("from the person");
    }

    // The first save of an attachment makes a new result, and the command makes one of the same name: neither side had it before.
    @Test
    void whatBothMadeAnewUnderOneNameIsKeptAndSaidToo() throws Exception {
        files.put("u1", "c1", "board.excalidraw", "attached".getBytes());
        push();
        volume.containerWrites("outputs/board.excalidraw", "from container");
        Path attached = files.resolve("u1", "c1", "board.excalidraw").orElseThrow();
        files.saveEdited("u1", "c1", "board.excalidraw", SessionWorkspaceService.versionOf(attached),
                FileBody.of("from the person".getBytes()));

        pull();
        pull();

        assertThat(local("outputs/board.excalidraw")).isEqualTo("from the person");
        assertThat(local("outputs/earlier versions/board (1).excalidraw")).isEqualTo("from container");
        assertThat(notes).extracting(NotBrought::reason).containsExactly(NotBrought.Reason.CHANGED_BY_PERSON);
        push();
        assertThat(new String(volume.files.get("outputs/board.excalidraw"))).isEqualTo("from the person");
    }

    @Test
    void aFileTheAgentChangedWhileTheContainerWorkedIsNotOverwrittenByTheOldOne() throws Exception {
        files.write("u1", "c1", "outputs/a.txt", "v1".getBytes());
        push();
        volume.containerWrites("outputs/a.txt", "from container");
        files.write("u1", "c1", "outputs/a.txt", "from agent".getBytes());

        pull();

        assertThat(local("outputs/a.txt")).isEqualTo("from agent");
        push();
        assertThat(new String(volume.files.get("outputs/a.txt"))).isEqualTo("from agent");
    }

    @Test
    void aFileTheAgentChangedIsNotDeletedWhenTheContainerRemovedTheOldOne() throws Exception {
        files.write("u1", "c1", "outputs/a.txt", "v1".getBytes());
        push();
        volume.containerRemoves("outputs/a.txt");
        files.write("u1", "c1", "outputs/a.txt", "v2 by agent".getBytes());

        pull();

        assertThat(local("outputs/a.txt")).isEqualTo("v2 by agent");
    }

    @Test
    void aRestartStartsFromTheVolumesListingAndKeepsWhatTheContainerHadWritten() throws Exception {
        files.put("u1", "c1", "in.csv", "a,b".getBytes());
        files.write("u1", "c1", "outputs/same.txt", "s".getBytes());
        push();
        volume.containerWrites("outputs/unpulled.txt", "left in the volume");
        volume.containerWrites("outputs/same.txt", "changed in the volume!");

        WorkspaceSync restarted = new WorkspaceSync(files, volume);
        volume.calls.clear();
        restarted.push("u1", "c1", "box", "vol", "1000:1000", notes);

        assertThat(local("outputs/unpulled.txt")).isEqualTo("left in the volume");
        assertThat(local("outputs/same.txt")).isEqualTo("changed in the volume!");
        // the files already in step are not sent again
        assertThat(volume.calls).doesNotContain("put");
    }

    private void bring(String text) throws Exception {
        new BroughtResults(files).bring("u1", "c1", "s1", "Work", "note.md", FileBody.of(text.getBytes()));
    }

    private void restartAndPush() throws Exception {
        sync = new WorkspaceSync(files, volume);
        push();
    }

    private String inVolume(String name) {
        return new String(volume.files.get(name));
    }

    @Test
    void aResultGivenAgainBeforeARestartReachesTheContainer_ofAnotherSizeOrTheSame() throws Exception {
        bring("v1");
        push();
        for (String next : List.of("a longer v2", "a longer v3")) {
            bring(next);
            restartAndPush();

            assertThat(local("outputs/Work/note.md")).isEqualTo(next);
            assertThat(inVolume("outputs/Work/note.md")).isEqualTo(next);
        }
        assertThat(local("outputs/Work/earlier versions/note (1).md")).isEqualTo("v1");
        assertThat(local("outputs/Work/earlier versions/note (2).md")).isEqualTo("a longer v2");
        assertThat(files.list("u1", "c1")).as("a version already kept is not kept twice").hasSize(3);

        volume.calls.clear();
        restartAndPush();
        assertThat(volume.calls).as("in step, so nothing is sent").doesNotContain("put");
    }

    @Test
    void whatTheContainerWroteInAResultIsKeptAfterARestart_whetherOrNotANewVersionCame() throws Exception {
        bring("v1");
        push();
        volume.containerWrites("outputs/Work/note.md", "v1 edited in the container");
        restartAndPush();
        assertThat(local("outputs/Work/note.md")).as("no new version came: the edit stands").isEqualTo("v1 edited in the container");

        files.write("u1", "c1", "outputs/Work/note.md", "v1".getBytes());
        push();
        volume.containerWrites("outputs/Work/note.md", "v1 edited again");
        bring("v2");
        restartAndPush();
        assertThat(inVolume("outputs/Work/note.md")).isEqualTo("v2");
        assertThat(local("outputs/Work/note.md")).isEqualTo("v2");
        assertThat(local("outputs/Work/earlier versions/note (1).md")).isEqualTo("v1");
        assertThat(local("outputs/Work/earlier versions/note (2).md")).isEqualTo("v1 edited again");
    }

    private void personSaves(String text) throws Exception {
        Path standing = files.resolve("u1", "c1", "outputs/board.excalidraw").orElseThrow();
        files.saveEdited("u1", "c1", "outputs/board.excalidraw", SessionWorkspaceService.versionOf(standing),
                FileBody.of(text.getBytes()));
    }

    @Test
    void whatThePersonSavedAfterARestartIsNotUndoneByTheVolumesOldCopy_ofAnotherSizeOrTheSame() throws Exception {
        for (String saved : List.of("drawn by the person", "v2")) {
            files.write("u1", "c1", "outputs/board.excalidraw", "v1".getBytes());
            push();
            sync = new WorkspaceSync(files, volume);
            personSaves(saved);

            push();

            assertThat(local("outputs/board.excalidraw")).isEqualTo(saved);
            assertThat(inVolume("outputs/board.excalidraw")).isEqualTo(saved);
            assertThat(notes).as("the container wrote nothing, so there is nothing to tell").isEmpty();
            files.turnBegins("u1", "c1");
        }
        volume.calls.clear();
        restartAndPush();
        assertThat(volume.calls).as("in step, so nothing is sent").doesNotContain("put");
    }

    @Test
    void whatTheContainerWroteBeforeARestartIsKeptAndSaidOnce_whenThePersonsStands() throws Exception {
        files.write("u1", "c1", "outputs/board.excalidraw", "v1".getBytes());
        push();
        volume.containerWrites("outputs/board.excalidraw", "from container");
        sync = new WorkspaceSync(files, volume);
        personSaves("from the person");

        volume.takeFails = true;
        assertThatThrownBy(this::push).isInstanceOf(IOException.class);
        volume.takeFails = false;
        push();
        pull();

        assertThat(local("outputs/board.excalidraw")).isEqualTo("from the person");
        assertThat(inVolume("outputs/board.excalidraw")).isEqualTo("from the person");
        assertThat(local("outputs/earlier versions/board (2).excalidraw")).isEqualTo("from container");
        assertThat(notes).extracting(NotBrought::reason).containsExactly(NotBrought.Reason.CHANGED_BY_PERSON);
    }

    @Test
    void aRestartSendsWhatIsMissingFromTheVolume() throws Exception {
        files.put("u1", "c1", "in.csv", "a,b".getBytes());

        new WorkspaceSync(files, volume).push("u1", "c1", "box", "vol", "1000:1000", notes);

        assertThat(volume.files).containsOnlyKeys("in.csv");
    }

    @Test
    void resultsThatCouldNotBeCopiedAreNamed_andComeWithTheNextCarry() throws Exception {
        push();
        volume.containerWrites("outputs/a.png", "a");
        volume.takeFails = true;
        pull();

        assertThat(notes).extracting(NotBrought::name).containsExactly("outputs/a.png");
        assertThat(notes).extracting(NotBrought::reason).containsExactly(NotBrought.Reason.UNAVAILABLE);

        volume.takeFails = false;
        pull();
        assertThat(local("outputs/a.png")).isEqualTo("a");
    }

    // The file came out of the volume and the workspace could not take it: a folder stands where the workspace still has a file.
    @Test
    void aResultTheWorkspaceFailedToWriteIsNamed_andComesWithTheNextCarry() throws Exception {
        files.write("u1", "c1", "outputs/a", "a file".getBytes());
        push();
        volume.containerRemoves("outputs/a");
        volume.containerWrites("outputs/a/b.txt", "result");
        pull();

        assertThat(notes).extracting(NotBrought::name).containsExactly("outputs/a/b.txt");
        assertThat(notes).extracting(NotBrought::reason).containsExactly(NotBrought.Reason.UNAVAILABLE);

        pull();
        assertThat(local("outputs/a/b.txt")).isEqualTo("result");
    }

    @Test
    void aFileOverTheLimitOrWithANameTheWorkspaceWouldChangeIsToldNotBroughtOut() throws Exception {
        files = SessionWorkspaceService.at(root, 8, 7);
        sync = new WorkspaceSync(files, volume);
        push();
        volume.containerWrites("outputs/big.bin", "123456789012");
        volume.containerWrites("outputs/.hidden", "x");

        pull();

        assertThat(notes).anySatisfy(n -> assertThat(n.note()).contains("outputs/big.bin").contains("over the file size limit"))
                .anySatisfy(n -> assertThat(n.note()).contains("outputs/.hidden").contains("not one a workspace file can have"));
        assertThat(files.resolve("u1", "c1", "outputs/big.bin")).isEmpty();
    }

    @Test
    void anEditedVideoComesOutPastTheLimitOfOtherFiles_keepsItsEarlierVersion_andLeavesNothingHalfReceived() throws Exception {
        files = SessionWorkspaceService.withMediaLimit(root, 8, 40);
        sync = new WorkspaceSync(files, volume);
        push();
        volume.containerWrites("outputs/clip.mp4", "the first cut of it");
        pull();
        files.turnBegins("u1", "c1");
        volume.containerWrites("outputs/clip.mp4", "the second cut, longer");
        volume.containerWrites("outputs/long.mov", "x".repeat(41));

        pull();

        assertThat(local("outputs/clip.mp4")).isEqualTo("the second cut, longer");
        assertThat(local("outputs/earlier versions/clip (1).mp4")).isEqualTo("the first cut of it");
        assertThat(notes).singleElement().extracting(NotBrought::note).asString().contains("outputs/long.mov").contains("over the file size limit");
        try (Stream<Path> left = Files.list(root.resolve(".incoming"))) {
            assertThat(left).isEmpty();
        }
    }

    @Test
    void aResultTheDiskHasNoRoomForStaysInTheSandboxAndIsTold() throws Exception {
        files = SessionWorkspaceService.withRoom(root, 100, r -> 100);
        sync = new WorkspaceSync(files, volume);
        push();
        volume.containerWrites("outputs/big.csv", "a,b");

        pull();

        assertThat(notes).singleElement().extracting(NotBrought::note).asString().contains("outputs/big.csv").contains("short of free space");
        assertThat(files.resolve("u1", "c1", "outputs/big.csv")).isEmpty();
    }

    @Test
    void aNewVolumeForgetsTheOldPictureAndStartsFromTheFilesAgain() throws Exception {
        files.put("u1", "c1", "in.csv", "a,b".getBytes());
        push();
        volume.files.clear();

        sync.forget("c1");
        push();

        assertThat(volume.files).containsOnlyKeys("in.csv");
    }
}
