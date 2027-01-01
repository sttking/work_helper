package com.daquv.quvi.service.workspace.shell;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Purpose: invariant — {@link ShellLimits} 의 한도는 실제로 걸린다. 역추적이 폭주하는 정규식과 이름 패턴은 run 의 단계 예산에서 끊기고,
 *          maxOutputChars 를 넘는 출력은 앞부분만 남긴 채 잘린 사실과 좁히는 법을 적으며(서로게이트 쌍을 가르지 않는다),
 *          maxStreamChars 를 넘는 파이프·파일·heredoc 은 run 을 멈추고, 시간 한도를 넘은 run 은 멈추며, 한 run 이 쓰는
 *          바이트·파일 수(옮겨 온 것 포함)가 한도를 넘으면 그 쓰기 전에 멈춘다 — 어느 경우에도
 *          run 은 던지지 않고 글과 0 이 아닌 종료 코드를 돌려준다.
 *
 * Rule: SBX-C3
 */
@Isolated
class ShellLimitsTest {

    private final MemoryShellFs fs = new MemoryShellFs(null);

    private Shell shell(int maxOutput, long maxStream, long regexSteps, Duration timeout) {
        return new Shell(fs, new ShellLimits(maxOutput, maxStream, regexSteps, timeout, 1_000_000_000L, 100_000));
    }

    private Shell writes(long maxWriteBytes, int maxWriteFiles) {
        return new Shell(fs, new ShellLimits(10_000, 1_000_000, 1_000_000, Duration.ofSeconds(10), maxWriteBytes,
                maxWriteFiles));
    }

    @Test
    void nestedQuantifierAgainstThirtyAsFinishesFast() {
        fs.put("a.txt", "a".repeat(30) + "\n");
        Shell shell = shell(10_000, 1_000_000, 1_000_000, Duration.ofSeconds(10));

        long start = System.nanoTime();
        ShellResult grep = shell.run("grep -E '(a+)+b' a.txt");
        ShellResult sed = shell.run("sed -E 's/(a+)+b/x/' a.txt");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        // JDK 의 반복 기억으로 끝나든 단계 예산에서 끊기든, 매치는 없고 run 은 돌아온다.
        assertThat(grep.exitCode()).isNotZero();
        assertThat(sed.output()).satisfiesAnyOf(
                out -> assertThat(out).isEqualTo("a".repeat(30) + "\n"),
                out -> assertThat(out).contains("pattern took too long"));
    }

    @Test
    void catastrophicBacktrackingStopsAtTheStepBudget() {
        fs.put("a.txt", "a".repeat(30) + "!\n");
        Shell shell = shell(10_000, 1_000_000, 1_000_000, Duration.ofSeconds(30));

        long start = System.nanoTime();
        ShellResult r = shell.run("grep -E '(.*a){12}!b' a.txt; echo after");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(r.exitCode()).isNotZero();
        assertThat(r.output()).isEqualTo("grep: pattern took too long (catastrophic backtracking?) — simplify it\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "echo %s",
            "find . -name '%s'",
            "find . -iname '%s'",
            "find . -path '%s'",
            "find . -ipath '%s'",
            "grep -r --include='%s' x .",
            "grep -r --exclude='%s' x .",
            "grep -r --exclude-dir='%s' x ."})
    void aNamePatternStopsAtTheStepBudget(String command) {
        String name = "a".repeat(100);
        fs.put(name + "/" + name, "x\n");
        Shell shell = shell(10_000, 1_000_000, 1_000_000, Duration.ofSeconds(30));

        long start = System.nanoTime();
        ShellResult r = shell.run(command.formatted("*a".repeat(12) + "*b") + "; echo after");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(r.exitCode()).isNotZero();
        assertThat(r.output()).contains("pattern took too long").doesNotContain("after");
    }

    @Test
    void outputPastTheCapKeepsTheHeadAndSaysHowToNarrow() {
        Shell shell = shell(100, 1_000_000, 1_000_000, Duration.ofSeconds(10));

        ShellResult r = shell.run("seq 1 1000");

        assertThat(r.truncated()).isTrue();
        assertThat(r.outputChars()).isEqualTo(3893);
        assertThat(r.output()).startsWith("1\n2\n3\n").endsWith("\n[output cut at 100 of 3893 characters — narrow it "
                + "with grep, head, tail or sed -n 'A,Bp']\n");
        assertThat(r.output().indexOf("[output cut")).isLessThanOrEqualTo(101);
    }

    @Test
    void theCutNeverSplitsASurrogatePair() {
        Shell shell = shell(5, 1_000_000, 1_000_000, Duration.ofSeconds(10));

        // 5 번째 글자가 서로게이트 쌍의 앞쪽이다.
        ShellResult r = shell.run("echo 'abcd😀😀😀'");

        assertThat(r.truncated()).isTrue();
        assertThat(r.output()).startsWith("abcd\n[output cut at 4 of ");
    }

    @Test
    void outputWithinTheCapIsWholeAndNotMarked() {
        ShellResult r = shell(100, 1_000_000, 1_000_000, Duration.ofSeconds(10)).run("echo hi");

        assertThat(r).isEqualTo(new ShellResult("hi\n", 0, 3, false));
    }

    @Test
    void anOversizedPipeStopsTheRun() {
        Shell shell = shell(10_000, 1000, 1_000_000, Duration.ofSeconds(10));

        ShellResult r = shell.run("seq 1 10000 | wc -l; echo after");

        assertThat(r.exitCode()).isNotZero();
        assertThat(r.output()).startsWith("seq: input too large for one command (").endsWith(" characters) — narrow it first\n")
                .doesNotContain("after");
    }

    @Test
    void anOversizedFileStopsTheRunBeforeItIsRead() {
        fs.put("big.txt", "x".repeat(5000));
        Shell shell = shell(10_000, 1000, 1_000_000, Duration.ofSeconds(10));

        assertThat(shell.run("cat big.txt").output()).startsWith("cat: input too large for one command (5000 ");
        assertThat(shell.run("grep x big.txt").output()).contains("input too large for one command");
        // 큰 파일도 head 로 앞을 보는 길은 없다 — 한도는 명령 하나가 쥐는 글 전체다.
        assertThat(shell.run("head -c 10 big.txt").exitCode()).isNotZero();
    }

    @Test
    void anOversizedHeredocStopsTheRun() {
        Shell shell = shell(10_000, 100, 1_000_000, Duration.ofSeconds(10));

        ShellResult r = shell.run("cat > out.txt <<'EOF'\n" + "line of text\n".repeat(20) + "EOF\n");

        assertThat(r.output()).contains("input too large for one command (260 characters)");
        assertThat(fs.exists("out.txt")).isFalse();
    }

    @Test
    void aRunPastTheTimeoutStops() {
        Shell shell = shell(10_000, 1_000_000_000L, 1_000_000_000L, Duration.ofMillis(200));

        long start = System.nanoTime();
        ShellResult r = shell.run("seq 1 1000000000 > /dev/null; echo after");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(r.exitCode()).isEqualTo(124);
        assertThat(r.output()).isEqualTo("seq: command took longer than 0.2s\n");
    }

    @Test
    void aForLoopOverTooManyItemsIsRefused() {
        Shell shell = shell(10_000, 1_000_000, 1_000_000, Duration.ofSeconds(10));

        ShellResult r = shell.run("for i in $(seq 1 1001); do echo $i; done");

        assertThat(r.exitCode()).isNotZero();
        assertThat(r.output()).isEqualTo("bash: for loop over 1001 items — the limit is 1000; narrow the list\n");
    }

    @Test
    void aLoopOfCopiesStopsAtTheFileCap() {
        fs.put("a.txt", "x\n").put("out/keep.txt", "");

        ShellResult r = writes(1_000_000, 5).run("for i in $(seq 1 20); do cp a.txt out/c$i.txt; done; echo after");

        assertThat(r.exitCode()).isNotZero();
        assertThat(r.output()).isEqualTo("cp: this call would write more than 5 files or 1 MB — write fewer or smaller "
                + "files per call\n");
        assertThat(fs.exists("out/c5.txt")).isTrue();
        assertThat(fs.exists("out/c6.txt")).isFalse();
    }

    @Test
    void writesPastTheByteCapStopBeforeTheFileIsWritten() {
        // seq 1 100 은 292 바이트 — 둘째 쓰기가 300 을 넘는다.
        ShellResult r = writes(300, 100).run("seq 1 100 > a.txt; seq 1 100 > b.txt; echo after");

        assertThat(r.exitCode()).isNotZero();
        assertThat(r.output()).contains("this call would write more than").doesNotContain("after");
        assertThat(fs.exists("a.txt")).isTrue();
        assertThat(fs.exists("b.txt")).isFalse();
    }

    @Test
    void movingAFolderCountsEveryFileInIt() {
        for (int i = 1; i <= 10; i++) {
            fs.put("d/f" + i + ".txt", "x");
        }

        ShellResult r = writes(1_000_000, 5).run("mv d e");

        assertThat(r.exitCode()).isNotZero();
        assertThat(r.output()).startsWith("mv: this call would write more than 5 files");
        assertThat(fs.exists("d/f1.txt")).isTrue();
        assertThat(fs.exists("e")).isFalse();
    }
}
