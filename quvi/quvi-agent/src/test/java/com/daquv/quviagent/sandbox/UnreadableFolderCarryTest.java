package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.workspace.FileBody;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * incident — a session left a folder its own user could not open in its volume; {@code find} ended with an error, so none of its
 * result files came out and the conversation could not be opened again. The scripts of {@link ContainerArgs} run here for
 * real, in a directory that stands for the volume.
 *
 * Rule: SBX-I12
 */
class UnreadableFolderCarryTest {

    @TempDir
    Path root;
    @TempDir
    Path temp;

    Path box;
    SessionWorkspaceService files;
    WorkspaceSync sync;
    List<NotBrought> notes = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!"root".equals(System.getProperty("user.name")), "root reads every folder");
        box = temp.resolve("box");
        files = SessionWorkspaceService.at(root, 1 << 20, 7);
        sync = restarted();
        Files.createDirectories(box.resolve("outputs"));
    }

    @AfterEach
    void readableAgain() throws Exception {
        new ProcessBuilder("chmod", "-R", "u+rwx", temp.toString()).start().waitFor();
    }

    private WorkspaceSync restarted() {
        SandboxSettings settings = new SandboxSettings(SandboxTier.TIER_1, "docker", "img:1", "1g", "1", 256, "64m",
                Duration.ofHours(2), Duration.ofDays(7), "1000:1000", DockerConnection.local(), false);
        return new WorkspaceSync(files, new DockerVolumeFiles(new LocalDocker(box), settings));
    }

    private void push() throws Exception {
        sync.push("u1", "c1", "box", "vol", "1000:1000", notes);
    }

    private void pull() throws Exception {
        sync.pull("u1", "c1", "box", notes);
    }

    private void inBox(String name, String content) throws Exception {
        Path file = box.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private void shut(String name) throws Exception {
        Files.setPosixFilePermissions(Files.createDirectories(box.resolve(name)), PosixFilePermissions.fromString("---------"));
    }

    private String local(String name) throws Exception {
        return Files.readString(files.resolve("u1", "c1", name).orElseThrow());
    }

    @Test
    void aConversationOpensOverAnUnreadableFolder_andItsResultsComeOut() throws Exception {
        files.put("u1", "c1", "in.csv", "a,b".getBytes());
        shut("tools/root/work");
        inBox("outputs/before.md", "before");

        push();

        assertThat(box.resolve("in.csv")).hasContent("a,b");
        assertThat(local("outputs/before.md")).isEqualTo("before");

        inBox("outputs/after.md", "after");
        pull();

        assertThat(local("outputs/after.md")).isEqualTo("after");
        assertThat(notes).as("nothing the person waits for was left").isEmpty();
    }

    @Test
    void whatCannotBeReadUnderOutputsIsTold_andTheOthersComeOut() throws Exception {
        push();
        inBox("outputs/report.md", "report");
        inBox("outputs/locked.md", "locked");
        Files.setPosixFilePermissions(box.resolve("outputs/locked.md"), PosixFilePermissions.fromString("---------"));
        shut("outputs/shut");

        pull();

        assertThat(local("outputs/report.md")).isEqualTo("report");
        assertThat(notes).extracting(NotBrought::name).containsExactlyInAnyOrder("outputs/locked.md", "outputs/shut");
    }

    @Test
    void aFileOfAFolderThatBecameUnreadableIsNotTakenForDeleted() throws Exception {
        files.write("u1", "c1", "outputs/kept/a.md", "a".getBytes());
        push();
        shut("outputs/kept");

        pull();

        assertThat(local("outputs/kept/a.md")).isEqualTo("a");
    }

    @Test
    void afterARestartTheContainersFileInAnUnreadableFolderIsNotOverwritten() throws Exception {
        files.write("u1", "c1", "outputs/kept/a.md", "old".getBytes());
        push();
        inBox("outputs/kept/a.md", "what the container wrote");
        shut("outputs/kept");

        sync = restarted();
        push();
        readableAgain();

        assertThat(box.resolve("outputs/kept/a.md")).hasContent("what the container wrote");
        pull();
        assertThat(local("outputs/kept/a.md")).isEqualTo("what the container wrote");
    }

    @Test
    void whatThePersonSavedStandsWhenTheFolderCanBeReadAgain_andTheContainersIsKeptAndSaid() throws Exception {
        files.write("u1", "c1", "outputs/kept/a.md", "old".getBytes());
        push();
        inBox("outputs/kept/a.md", "what the container wrote");
        shut("outputs/kept");
        sync = restarted();
        files.saveEdited("u1", "c1", "outputs/kept/a.md",
                SessionWorkspaceService.versionOf(files.resolve("u1", "c1", "outputs/kept/a.md").orElseThrow()),
                FileBody.of("from the person".getBytes()));
        push();
        readableAgain();
        notes.clear();

        pull();
        push();

        assertThat(local("outputs/kept/a.md")).isEqualTo("from the person");
        assertThat(box.resolve("outputs/kept/a.md")).hasContent("from the person");
        assertThat(local("outputs/kept/earlier versions/a (2).md")).isEqualTo("what the container wrote");
        assertThat(notes).extracting(NotBrought::reason).containsExactly(NotBrought.Reason.CHANGED_BY_PERSON);
    }

    @Test
    void aFileTheVolumeNeverHadIsSentOnceTheFolderCanBeReadAgain() throws Exception {
        shut("outputs/kept");
        files.write("u1", "c1", "outputs/kept/a.md", "mine".getBytes());
        push();
        readableAgain();

        pull();
        push();

        assertThat(local("outputs/kept/a.md")).isEqualTo("mine");
        assertThat(box.resolve("outputs/kept/a.md")).hasContent("mine");
    }

    @Test
    void aVolumeThatCannotBeListedAtAllIsStillAFailure() throws Exception {
        Files.delete(box.resolve("outputs"));
        Files.delete(box);

        assertThatThrownBy(this::pull).isInstanceOf(IOException.class);
    }
}
