package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.workspace.Workspace.Entry;
import com.daquv.quviagent.workspace.WorkspaceFileKinds;

/**
 * invariant — when the person uploaded files to this conversation the turn's prompt names them, and with none uploaded
 * the prompt carries no trace; files the agent made under {@code outputs/} are not uploads. Ported from quvi-data's
 * {@code OrchestratorAttachedFilesBlockTest}.
 *
 * <p>2026-11-11: with a report open in the Canvas, "in last week's report format" sent the model to the Canvas without
 * looking at the attachment — the prompt had no sign of it.
 *
 * Rule: AGH-I27
 */
class AttachedFilesBlockTest {

    private static Entry entry(String name) {
        return new Entry(name, 10, WorkspaceFileKinds.kindOf(name), Instant.EPOCH);
    }

    @Test
    void uploadedFilesAreNamed_andOutputsAreNot() {
        String block = NativeLoopSession.attachedFilesBlock(List.of(
                entry("지난주 보고서.pdf"), entry("outputs/report-16/index.html"), entry("매출.xlsx")));

        assertThat(block).contains("`지난주 보고서.pdf`", "`매출.xlsx`").doesNotContain("outputs/");
        assertThat(block).endsWith("\n\n");
    }

    @Test
    void noUploadedFile_noTrace() {
        assertThat(NativeLoopSession.attachedFilesBlock(List.of())).isEmpty();
        assertThat(NativeLoopSession.attachedFilesBlock(List.of(entry("outputs/a.html")))).isEmpty();
    }

    @Test
    void filesUnpackedFromAZipDoNotPushAnUploadedFileOutOfTheList() {
        List<Entry> files = new ArrayList<>(IntStream.rangeClosed(1, NativeLoopSession.ATTACHED_FILES_SHOWN + 3)
                .mapToObj(i -> entry("a/f" + i + ".csv")).toList());
        files.add(entry("report.pdf"));

        assertThat(NativeLoopSession.attachedFilesBlock(files)).contains("`report.pdf`");
    }

    @Test
    void aLongListIsCut_andSaysHowManyMore() {
        List<Entry> many = IntStream.rangeClosed(1, NativeLoopSession.ATTACHED_FILES_SHOWN + 3)
                .mapToObj(i -> entry("f" + i + ".csv")).toList();

        String block = NativeLoopSession.attachedFilesBlock(many);

        assertThat(block).contains("`f" + NativeLoopSession.ATTACHED_FILES_SHOWN + ".csv`")
                .doesNotContain("`f" + (NativeLoopSession.ATTACHED_FILES_SHOWN + 1) + ".csv`")
                .contains(" and 3 more");
    }
}
