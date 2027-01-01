package com.daquv.quvi.service.workspace.shell;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/**
 * Purpose: refactor-safety — 모델이 익히 아는 bash 의 꼴이 같은 출력을 낸다. 파이프·{@code &&}·{@code ||}·리다이렉트·heredoc·
 *          glob·for 가 이어지고, grep·sed·head·tail·wc·sort·uniq·cut·tr·diff 가 GNU 와 같은 줄을 돌려주며(BRE 와 ERE 가 갈린다),
 *          {@code tail -c +N} 으로 이어 읽으면 모든 글자에 닿는다.
 */
class ShellCommandsTest {

    private final MemoryShellFs fs = new MemoryShellFs("in/");
    private final Shell shell = new Shell(fs, new ShellLimits(100_000, 1_000_000, 10_000_000, Duration.ofSeconds(10),
            1_000_000_000L, 100_000));

    private String out(String script) {
        ShellResult r = shell.run(script);
        assertThat(r.exitCode()).as(r.output()).isZero();
        return r.output();
    }

    @Test
    void pipesAndExitStatusesChain() {
        fs.put("in/a.txt", "b\na\nc\na\n");

        assertThat(out("cat in/a.txt | sort | uniq -c | sort -rn | head -n 1")).isEqualTo("      2 a\n");
        assertThat(out("grep -q zzz in/a.txt || echo none && echo after")).isEqualTo("none\nafter\n");
        assertThat(shell.run("grep zzz in/a.txt").exitCode()).isEqualTo(1);
    }

    @Test
    void aHeredocWritesAFileThatReadsBack_andAppendAdds() {
        out("""
                mkdir -p outputs/site
                cat > outputs/site/index.html <<'EOF'
                <p>$NOT_EXPANDED</p>
                EOF
                echo '<p>two</p>' >> outputs/site/index.html
                """);

        assertThat(fs.text("outputs/site/index.html")).isEqualTo("<p>$NOT_EXPANDED</p>\n<p>two</p>\n");
    }

    @Test
    void grepNumbersLinesAcrossFilesAndRecursesWithInclude() {
        fs.put("in/a.html", "x\n<div data-qid=\"q1\">\n").put("in/b.js", "data-qid=\"q1\"\n").put("in/c.css", "q1\n");

        assertThat(out("grep -n 'data-qid=\"q1\"' in/a.html in/b.js"))
                .isEqualTo("in/a.html:2:<div data-qid=\"q1\">\nin/b.js:1:data-qid=\"q1\"\n");
        assertThat(out("grep -rl q1 --include='*.html' in")).isEqualTo("in/a.html\n");
        assertThat(out("grep -c q1 in/c.css")).isEqualTo("1\n");
    }

    @Test
    void breAndEreDisagreeOnBareParenthesesAndPlus() {
        fs.put("in/t.txt", "ab+\naab\n(x)\n");

        assertThat(out("grep 'b+' in/t.txt")).isEqualTo("ab+\n");
        assertThat(out("grep -E 'a+b' in/t.txt")).isEqualTo("ab+\naab\n");
        assertThat(out("grep '(x)' in/t.txt")).isEqualTo("(x)\n");
        assertThat(out("grep -F '(x)' in/t.txt")).isEqualTo("(x)\n");
        assertThat(out("grep -o '[[:digit:]]*x' in/t.txt || true")).isEqualTo("x\n");
    }

    @Test
    void sedPrintsARangeAndEditsInPlace() {
        StringBuilder lines = new StringBuilder();
        for (int i = 1; i <= 30; i++) lines.append("line ").append(i).append('\n');
        fs.put("outputs/f.txt", lines.toString());

        assertThat(out("sed -n '10,12p' outputs/f.txt")).isEqualTo("line 10\nline 11\nline 12\n");
        out("sed -i 's/line 1$/first/; /line 3[0-9]/d' outputs/f.txt");
        assertThat(fs.text("outputs/f.txt")).startsWith("first\nline 2\n").doesNotContain("line 30");
        assertThat(out("sed -E 's/(line) ([0-9]+)/\\2-\\1/' outputs/f.txt | head -n 2")).isEqualTo("first\n2-line\n");
    }

    @Test
    void tailFromAnOffsetReachesEveryCharacter() {
        String body = "가나다".repeat(400);
        fs.put("in/long.txt", body);

        StringBuilder seen = new StringBuilder();
        for (int start = 1; start <= body.length(); start += 500) {
            seen.append(out("tail -c +" + start + " in/long.txt | head -c 500"));
        }

        assertThat(seen.toString()).isEqualTo(body);
    }

    @Test
    void textToolsMatchGnu() {
        fs.put("in/c.csv", "code,name,amt\n01,a,3\n02,b,10\n");

        assertThat(out("cut -d, -f2 in/c.csv | tail -n +2")).isEqualTo("a\nb\n");
        assertThat(out("sort -t, -k3 -n in/c.csv | head -n 2 | tail -n 1")).isEqualTo("01,a,3\n");
        assertThat(out("wc -l < in/c.csv")).isEqualTo("3\n");
        assertThat(out("echo Hello | tr a-z A-Z")).isEqualTo("HELLO\n");
        assertThat(out("printf '%s=%d\\n' x 4")).isEqualTo("x=4\n");
    }

    @Test
    void globsAndForLoopsExpand_andAGlobWithNoMatchStaysAsWritten() {
        fs.put("in/a.csv", "1\n").put("in/b.csv", "2\n").put("in/c.txt", "3\n");

        assertThat(out("for f in in/*.csv; do echo \"$f\"; done")).isEqualTo("in/a.csv\nin/b.csv\n");
        assertThat(out("ls in/*.csv")).isEqualTo("in/a.csv\nin/b.csv\n");
        assertThat(shell.run("cat in/*.json").output()).contains("in/*.json");
    }

    @Test
    void quotingKeepsSpacesAndEscapes() {
        fs.put("in/my file.txt", "x\n");

        assertThat(out("cat 'in/my file.txt'")).isEqualTo("x\n");
        assertThat(out("cat in/my\\ file.txt")).isEqualTo("x\n");
        assertThat(out("echo \"a  b\" 'c\"d' e\\'f")).isEqualTo("a  b c\"d e'f\n");
    }

    @Test
    void diffUnifiedShowsTheChangedLine() {
        fs.put("in/a.txt", "1\n2\n3\n").put("in/b.txt", "1\nTWO\n3\n");

        ShellResult r = shell.run("diff -u in/a.txt in/b.txt");

        assertThat(r.exitCode()).isEqualTo(1);
        assertThat(r.output()).contains("--- in/a.txt").contains("+++ in/b.txt").contains("-2\n").contains("+TWO\n");
    }

    @Test
    void moveCopyAndRemoveInsideTheWritableArea() {
        out("mkdir -p outputs/a && echo hi > outputs/a/x.txt && cp outputs/a/x.txt outputs/y.txt && mv outputs/a/x.txt outputs/z.txt && rm -r outputs/a");

        assertThat(fs.exists("outputs/a")).isFalse();
        assertThat(fs.text("outputs/y.txt")).isEqualTo("hi\n");
        assertThat(fs.text("outputs/z.txt")).isEqualTo("hi\n");
    }
}
