package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * invariant — a line typed into a terminal is recorded as typed only when the remote echoed all of it; anything else is recorded as
 * hidden, without its content or its length.
 *
 * Rule: RD-I31, RD-I35
 */
class ShellInputLinesTest {

    private final List<String> recorded = new ArrayList<>();
    private final ShellInputLines lines = new ShellInputLines(recorded::add);

    @Test
    void anEchoedLineIsRecordedAsTypedWhateverStandsBetweenItsCharacters() {
        for (char c : "ls -l\r".toCharArray()) {
            lines.typed(String.valueOf(c));
            lines.shown(c == '\r' ? "\r\n" : "\u001b[1m" + c);
        }
        lines.typed("한글 경로\r\n");
        lines.shown("한글 경로\r\n");

        assertThat(recorded).containsExactly("ls -l", "한글 경로");
    }

    @Test
    void aSecretTypedWithTheEchoOffIsHiddenAtTheNextLineBreakAndTheLinesAfterItAreRecorded() {
        lines.typed("sudo id\r");
        lines.shown("sudo id\r\n[sudo] password: ");
        lines.typed("s3cret-pw\r");
        lines.shown("\r\nuid=0\r\n$ ");
        lines.typed("whoami\r");
        lines.shown("whoami\r\nroot\r\n");

        assertThat(recorded).containsExactly("sudo id", ShellInputLines.hidden(), "whoami");
    }

    @Test
    void aLineOnlyPartlyShownIsHiddenWhole() {
        lines.typed("abc-secret\r");
        lines.shown("abc\r\n");

        assertThat(recorded).containsExactly(ShellInputLines.hidden());
    }

    @Test
    void whatIsLeftAtTheCloseIsSettledTheSameWay() {
        lines.typed("half");
        lines.shown("half");
        lines.close();
        lines.typed("typed at a prompt");
        lines.close();

        assertThat(recorded).containsExactly("half", ShellInputLines.hidden());
    }

    @Test
    void aPastedLineIsRecordedWithoutTheMarksAroundItEvenWhenOneIsSplitOverTwoCalls() {
        lines.typed("\u001b[200~df -h\u001b[201~");
        lines.shown("\u001b[7mdf -h\u001b[27m");
        lines.typed("\r");
        lines.shown("\r\n");
        lines.typed("\u001b[20");
        lines.typed("0~uptime\u001b");
        lines.typed("[201~\r");
        lines.shown("uptime\r\n");

        assertThat(recorded).containsExactly("df -h", "uptime");
    }

    @Test
    void aLineRecalledOrEditedWithKeysIsRecordedAsSuchWithOnlyTheTextTypedIntoIt() {
        lines.typed("\u001b[A");
        lines.shown("git status");
        lines.typed("\r");
        lines.shown("\r\n");
        lines.typed("\u001bOA");
        lines.shown("git status");
        lines.typed(" -s\r");
        lines.shown(" -s\r\n");
        lines.typed("\u001b\u001b[A\r");
        lines.typed("\u001b\r");

        assertThat(recorded).containsExactly(ShellInputLines.edited(), ShellInputLines.edited() + "  -s", ShellInputLines.edited(),
                ShellInputLines.edited());
    }

    @Test
    void aSecretStaysHiddenWhenAKeyOrAPasteIsPartOfIt() {
        lines.typed("s3c\u001b[Dret\r");
        lines.shown("\r\n");
        lines.typed("\u001b[200~s3cret\u001b[201~\r");
        lines.shown("\r\n");

        assertThat(recorded).containsExactly(ShellInputLines.hidden(), ShellInputLines.hidden());
    }

    @Test
    void whatTheTerminalReportsByItselfIsNoPartOfALine() {
        lines.typed("\u001b[I\u001b[12;40R\u001b[?1;2c\u001b[<0;3;4M\u001b]11;rgb:0000/0000/0000\u001b\\");
        lines.typed("ls\r");
        lines.shown("ls\r\n");

        assertThat(recorded).containsExactly("ls");
    }

    @Test
    void textTypedInsideAnUnknownSequenceLeavesAMark() {
        lines.typed("\u001b]rm -rf x\u0007\r");

        assertThat(recorded).containsExactly(ShellInputLines.edited());
    }

    @Test
    void aLineThatNeverEndsIsCutIntoPiecesEachSettledByItself() {
        String piece = "x".repeat(ShellInputLines.PIECE);
        lines.typed(piece + "y");
        lines.shown(piece);

        assertThat(recorded).containsExactly(piece);
    }
}
