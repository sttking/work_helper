package com.daquv.quvi.service.workspace.shell;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — shell 은 작업 공간 밖에 닿지 않는다. 뿌리를 벗어나는 경로({@code ..}, 절대 경로, {@code ~}, 역슬래시,
 *          {@code cd ..})는 ShellFs 에 닿기 전에 거절되고, 호스트가 거절한 쓰기는 호스트의 message 그대로 돌아오며,
 *          agent 의 실수(없는 명령, 지원하지 않는 옵션·구문)는 예외가 아니라 출력의 글과 0 이 아닌 종료 코드가 된다.
 *          (MemoryShellFs 는 정규화되지 않은 경로를 받으면 시험을 깨뜨린다 — 막지 못한 경로는 그 자리에서 드러난다.)
 *
 * Rule: SBX-C3
 */
class ShellIsolationTest {

    private final MemoryShellFs fs = new MemoryShellFs("inputs/")
            .put("inputs/data.csv", "id,name\n1,alpha\n")
            .put("outputs/keep.txt", "keep\n");
    private final Shell shell = new Shell(fs, new ShellLimits(10_000, 1_000_000, 10_000_000, Duration.ofSeconds(10),
            1_000_000_000L, 100_000));

    @Test
    void pathsThatLeaveTheWorkspaceAreRefusedBeforeTheFilesystemSeesThem() {
        for (String script : new String[] {
                "cat ../secret.txt", "cat outputs/../../secret.txt", "cat /etc/passwd", "ls /", "cat ~/x",
                "cat 'outputs\\keep.txt'", "echo x > ../escape.txt", "echo x > /tmp/escape.txt", "cp outputs/keep.txt ..",
                "find / -name passwd", "grep -r root /etc", "sed -n 1p /etc/passwd", "diff /etc/passwd outputs/keep.txt"}) {
            ShellResult r = shell.run(script);
            assertThat(r.exitCode()).as(script).isNotZero();
            assertThat(r.output()).as(script).containsAnyOf("leaves the workspace", "relative to the workspace",
                    "backslashes are not path separators");
        }
    }

    @Test
    void cdStaysInsideTheWorkspace() {
        ShellResult r = shell.run("cd outputs && cd ../.. ; pwd; cd ..; pwd; cd /; pwd");

        assertThat(r.output()).isEqualTo("bash: cd: ../..: leaves the workspace — paths are relative to the workspace\n"
                + "outputs\n.\nbash: cd: /: paths are relative to the workspace — drop the leading /\n.\n");
    }

    @Test
    void dotDotInsideTheWorkspaceStillWorks() {
        assertThat(shell.run("cd outputs && cat ../inputs/data.csv").output()).isEqualTo("id,name\n1,alpha\n");
    }

    @Test
    void theWorkspaceRootCannotBeRemoved() {
        ShellResult r = shell.run("rm -rf . ; rm -rf ./ ; rm -rf outputs/.. ; cd outputs; rm -rf ..; cd ..; ls");

        assertThat(r.output()).contains("refusing to remove").endsWith("inputs\noutputs\n");
        assertThat(fs.exists("outputs/keep.txt")).isTrue();
    }

    @Test
    void aWriteTheHostRefusesComesBackWithTheHostsMessage() {
        for (String script : new String[] {
                "echo x > inputs/new.txt", "echo x >> inputs/data.csv", "sed -i 's/a/b/' inputs/data.csv",
                "rm inputs/data.csv", "mv inputs/data.csv outputs/", "cp outputs/keep.txt inputs/", "touch inputs/t",
                "mkdir inputs/sub", "sort -o inputs/data.csv inputs/data.csv", "echo x | tee inputs/t"}) {
            ShellResult r = shell.run(script);
            assertThat(r.exitCode()).as(script).isNotZero();
            assertThat(r.output()).as(script).contains(MemoryShellFs.READ_ONLY_MESSAGE);
        }
        assertThat(fs.text("inputs/data.csv")).isEqualTo("id,name\n1,alpha\n");
    }

    @Test
    void unknownCommandNamesWhatIsAvailable() {
        Shell withHost = new Shell(fs, new ShellLimits(10_000, 1_000_000, 10_000_000, Duration.ofSeconds(10),
            1_000_000_000L, 100_000))
                .register("view", io -> 0);

        ShellResult r = withHost.run("python3 -c 'import os'");

        assertThat(r.exitCode()).isEqualTo(127);
        assertThat(r.output()).startsWith("bash: python3: command not found — available: basename cat cd cp cut diff")
                .contains(" view ").contains(" grep ").contains(" sed ");
    }

    @Test
    void noOsProcessOrFileIsRunnable() {
        assertThat(shell.run("./run.sh").output()).contains("running files is not supported here");
        assertThat(shell.run("bash -c ls").exitCode()).isEqualTo(127);
        assertThat(shell.run("curl https://example.com").exitCode()).isEqualTo(127);
    }

    @Test
    void unsupportedOptionsNameTheOptionAndWhatIsSupported() {
        ShellResult r = shell.run("sort -V outputs/keep.txt");

        assertThat(r.exitCode()).isEqualTo(2);
        assertThat(r.output()).startsWith("sort: option -V is not supported here — supported: ").contains("-k").contains("-n");
        assertThat(shell.run("grep -P '\\d' outputs/keep.txt").output()).contains("-P (Perl regex) is not supported here");
        assertThat(shell.run("find . -exec rm {} \\;").output()).contains("-exec is not supported here");
        assertThat(shell.run("sed -n 'h;G' outputs/keep.txt").output()).contains("hold space");
    }

    @Test
    void unsupportedConstructsNameTheConstruct() {
        assertThat(shell.run("while true; do echo; done").output()).contains("while loops are not supported here");
        assertThat(shell.run("if true; then echo; fi").output()).contains("if statements are not supported here");
        assertThat(shell.run("X=1; echo $X").output()).contains("variables are not supported here");
        assertThat(shell.run("sleep 100 &").output()).contains("background jobs (&) are not supported here");
        assertThat(shell.run("echo $HOME").output()).contains("$HOME is not set");
        assertThat(shell.run("echo $((1+2))").output()).contains("arithmetic");
        assertThat(shell.run("cat <(ls)").output()).contains("process substitution");
        assertThat(shell.run("echo 'open").exitCode()).isEqualTo(2);
    }

    @Test
    void environmentIsInvisible() {
        // 환경 변수는 하나도 읽지 않는다 — PATH 도 HOME 도 펼쳐지지 않는다.
        assertThat(shell.run("echo \"$PATH\"").output()).contains("$PATH is not set");
        assertThat(shell.run("echo ~").output()).isEqualTo("~\n");
    }
}
