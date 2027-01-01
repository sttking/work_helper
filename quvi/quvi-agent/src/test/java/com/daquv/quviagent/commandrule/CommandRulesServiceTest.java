package com.daquv.quviagent.commandrule;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.commandrule.CommandJudgement.AutoBecause;
import com.daquv.quviagent.commandrule.CommandJudgement.Verdict;
import com.daquv.quviagent.commandrule.VerdictReason.Source;
import com.daquv.quviagent.remotedir.RemoteDirSettings;

/**
 * invariant — a host's always-ask patterns only add asks: a command, a pulled or pushed path, or the start directory a
 * command runs in that contains one is asked, with the pattern named first and the base rules' reasons after; nothing else
 * changes. A pull is judged as a read and a push as a write. The server never counts a remembered approval, and its
 * judgement trusts the git organisations the deployment lists.
 *
 * Rule: RD-I4, RD-C4, RD-I32
 */
class CommandRulesServiceTest {

    private final CommandRulesService rules = new CommandRulesService(new RemoteDirSettings("", "", "", List.of("github.com/acme")));

    private static final String DIR_WHY = "명령이 실행되는 시작 디렉토리(/srv/app/secrets)에 이 서버의 관리자가 '항상 승인받기'로 정한 내용(secrets)이 들어 있어요.";

    private static VerdictReason alwaysAsk(String p) {
        return new VerdictReason(p, "이 서버의 관리자가 '항상 승인받기'로 정한 내용(" + p + ")이 들어 있어요.", Source.ALWAYS_ASK);
    }

    private CommandJudgement exec(RuleKind kind, String command, List<String> patterns, String dir) {
        return rules.judge(kind, CommandRulesService.REMOTE_EXEC, Map.of("command", command), patterns, dir);
    }

    @Test
    void withNoPatternTheCallIsTheBaseRulesJudgement() {
        assertEquals(CommandJudgement.auto(AutoBecause.READ_ONLY), exec(RuleKind.CUSTOMER, "ls -la", List.of(), "/srv/app"));
        assertEquals(CommandJudgement.auto(AutoBecause.INTERNAL), exec(RuleKind.FLEET, "terraform plan", List.of(), "/srv/infra"));
        assertEquals(Verdict.ASK, exec(RuleKind.CUSTOMER, "terraform plan", List.of(), "/srv/infra").verdict());
    }

    @Test
    void aPatternInTheCommandAsksEvenAReadAndNamesItselfFirst() {
        assertEquals(CommandJudgement.ask(List.of(alwaysAsk("/etc/app"))),
                exec(RuleKind.CUSTOMER, "cat /etc/app/config.yml", List.of("/etc/app", "/var/other"), "/srv"));
        CommandJudgement j = exec(RuleKind.FLEET, "rm /etc/app/x", List.of("/etc/app"), null);
        assertEquals(Verdict.ASK, j.verdict());
        assertEquals(List.of(Source.ALWAYS_ASK, Source.BASE), j.reasons().stream().map(VerdictReason::source).toList());
    }

    @Test
    void aPatternInTheDirectoryAsksACommandThatDoesNotNameIt() {
        assertEquals(CommandJudgement.ask(List.of(new VerdictReason("secrets", DIR_WHY, Source.ALWAYS_ASK))),
                exec(RuleKind.CUSTOMER, "ls", List.of("secrets", "secrets", ""), "/srv/app/secrets"));
        // Named in the command too, it is asked once, as the command's.
        assertEquals(CommandJudgement.ask(List.of(alwaysAsk("secrets"))),
                exec(RuleKind.FLEET, "ls secrets", List.of("secrets"), "/srv/app/secrets"));
        CommandJudgement both = exec(RuleKind.FLEET, "rm x", List.of("secrets"), "/srv/app/secrets");
        assertEquals(List.of("secrets", "rm"), both.reasons().stream().map(VerdictReason::part).toList());
    }

    @Test
    void aPullIsAReadAndAPushAWriteThatOnlyAnInternalBoxTakesUnaskedAndAPatternInThePathAsksEither() {
        assertEquals(CommandJudgement.auto(AutoBecause.READ_ONLY),
                rules.judge(RuleKind.CUSTOMER, CommandRulesService.REMOTE_PULL, Map.of("path", "/srv/app/log.txt"), List.of(), "/srv/app"));
        assertEquals(CommandJudgement.ask(List.of(alwaysAsk("/srv/app/keys"))),
                rules.judge(RuleKind.CUSTOMER, CommandRulesService.REMOTE_PULL, Map.of("path", "/srv/app/keys/a.pem"),
                        List.of("/srv/app/keys"), "/srv/app"));
        assertEquals(CommandJudgement.auto(AutoBecause.INTERNAL), push(RuleKind.FLEET, "/srv/app/x", List.of(), "/srv/app"));
        assertEquals(CommandJudgement.ask(List.of(alwaysAsk("/srv/app/keys"))), push(RuleKind.FLEET, "/srv/app/keys/a", List.of("/srv/app/keys"), "/srv/app"));
        assertEquals(List.of("push-startup"), push(RuleKind.FLEET, "~/.bashrc", List.of(), "~").askKinds());
        assertEquals(List.of("push-secret"), push(RuleKind.FLEET, "~/app/prod.env", List.of(), "~/app").askKinds());
        assertEquals(List.of("push"), push(RuleKind.FLEET, "/srv/application", List.of(), "/srv/app").askKinds());
        assertEquals(List.of("push-work"), push(RuleKind.CUSTOMER, "/srv/app/x", List.of(), "/srv/app").askKinds());
        assertEquals(List.of("push-tmp"), push(RuleKind.CUSTOMER, "/tmp/x", List.of(), "/tmp").askKinds());
    }

    @Test
    void whatAScriptPushedToAnInternalBoxHoldsIsAskedAndCountedByItsOwnKinds() {
        byte[] script = "sudo ls\nrm a\nssh b\nrm c\n".getBytes(StandardCharsets.UTF_8);
        CommandJudgement j = rules.judge(RuleKind.FLEET, CommandRulesService.REMOTE_PUSH, Map.of("path", "~/app/x.sh"), List.of(), "~/app", script);
        assertEquals(List.of("sudo ls", "rm a", "ssh b", "rm c"), j.reasons().stream().map(VerdictReason::part).toList());
        assertEquals(List.of("privilege", "delete", "remote"), j.askKinds());
        byte[] many = "rm 1\nrm 2\nrm 3\nrm 4\nrm 5\nrm 6\nrm 7\nrm 8\nrm 9\nsystemctl restart a\nage -d x\nsudo ls\n".getBytes(StandardCharsets.UTF_8);
        assertEquals(List.of("delete", "service", "secrets", "privilege"),
                rules.judge(RuleKind.FLEET, CommandRulesService.REMOTE_PUSH, Map.of("path", "~/app/x.sh"), List.of(), "~/app", many).askKinds());
        assertEquals(CommandJudgement.auto(AutoBecause.INTERNAL),
                rules.judge(RuleKind.FLEET, CommandRulesService.REMOTE_PUSH, Map.of("path", "~/app/x.md"), List.of(), "~/app", script));
        assertEquals(List.of("push-work"),
                rules.judge(RuleKind.CUSTOMER, CommandRulesService.REMOTE_PUSH, Map.of("path", "~/app/x.sh"), List.of(), "~/app", script).askKinds());
    }

    private CommandJudgement push(RuleKind kind, String path, List<String> alwaysAsk, String dir) {
        return rules.judge(kind, CommandRulesService.REMOTE_PUSH, Map.of("path", path), alwaysAsk, dir);
    }

    @Test
    void theServerNeverCountsARememberedApprovalAndTrustsTheDeploymentsGitOrganisations() {
        assertEquals(Verdict.ASK, exec(RuleKind.CUSTOMER, "rm -rf build", List.of(), null).verdict());
        assertEquals(CommandJudgement.auto(AutoBecause.INTERNAL),
                exec(RuleKind.FLEET, "git clone https://github.com/acme/tools", List.of(), "/srv"));
        assertEquals(Verdict.ASK, exec(RuleKind.FLEET, "git clone https://github.com/other/tools", List.of(), "/srv").verdict());
    }

    // What stays in one's own work or /tmp is counted apart from what may destroy another's; a doubtful path counts as the heavier kind.
    @Test
    void aWriteOrDeletionInOnesOwnPlaceIsAKindOfItsOwn() {
        Map<String, String> kindOf = Map.ofEntries(Map.entry("ls > out/x.sh", "redirect-work"), Map.entry("echo a > ~/x", "redirect-work"),
                Map.entry("echo a > .bashrc", "push-startup"), Map.entry("cp a.txt x.sh", "files"),
                Map.entry("echo a > /tmp/d/x", "redirect-tmp"), Map.entry("echo a > /etc/x", "redirect"), Map.entry("echo a > ../x", "redirect"),
                Map.entry("echo a > /tmp/../etc/x", "redirect"), Map.entry("echo a > \"$F\"", "redirect"),
                Map.entry("rm -rf /tmp/d", "delete-tmp"), Map.entry("rm x", "delete"), Map.entry("rm /tmp/d /srv/x", "delete"),
                Map.entry("rm -rf /tmp/", "delete"), Map.entry("rm /tmp/../etc/x", "delete"), Map.entry("rm \"/tmp/$F\"", "delete"));
        kindOf.forEach((command, kind) ->
                assertEquals(kind, exec(RuleKind.FLEET, command, List.of(), "/srv/app").askKinds().get(0), command));
    }
}
