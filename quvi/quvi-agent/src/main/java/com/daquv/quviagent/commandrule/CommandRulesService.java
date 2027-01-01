package com.daquv.quviagent.commandrule;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.commandrule.CommandRules.Options;
import com.daquv.quviagent.commandrule.CommandRules.PathOp;
import com.daquv.quviagent.remotedir.RemoteDirSettings;
import com.daquv.quviagent.words.Words;

/**
 * 원격 호출 하나에 command rules 를 건다 — 기본 규칙({@link CommandRules})에 그 서버의 항상 승인받기 패턴과 배포의 신뢰하는 git 조직을 더해.
 * 패턴은 묻는 것을 더할 뿐 무엇도 묻지 않게 만들지 못한다. 모든 호출을 판정하며 판정을 건너뛰는 길은 없다.
 */
@Service
public class CommandRulesService {

    public static final String REMOTE_EXEC = "remote_exec";
    public static final String REMOTE_PULL = "remote_pull";
    public static final String REMOTE_PUSH = "remote_push";

    private final RemoteDirSettings settings;

    public CommandRulesService(RemoteDirSettings settings) {
        this.settings = settings;
    }

    /**
     * {@code alwaysAsk}: 그 서버의 항상 승인받기 패턴, 없으면 빈 목록. {@code inDir}: 명령이 도는 시작 디렉토리, 모르면 null — 그 안의 패턴은
     * 명령 안의 패턴처럼 묻게 하고, {@code tmp} 아래면 읽기 전용 목록 밖의 명령을 묻는다. pull·push 의 {@code path} 는 이미 디렉토리에 맞춰
     * 푼 경로다.
     */
    public CommandJudgement judge(RuleKind kind, String tool, Map<String, ?> args, List<String> alwaysAsk, String inDir) {
        return judge(kind, tool, args, alwaysAsk, inDir, null);
    }

    /** {@code remembered}: 사람이 이 명령을 다시 묻지 않기로 했고 그것이 서 있다. */
    public CommandJudgement judge(RuleKind kind, String tool, Map<String, ?> args, List<String> alwaysAsk, String inDir, boolean remembered) {
        return judge(kind, tool, args, alwaysAsk, inDir, null, remembered);
    }

    /** {@code content}: push 가 쓸 바이트. */
    public CommandJudgement judge(RuleKind kind, String tool, Map<String, ?> args, List<String> alwaysAsk, String inDir, byte[] content) {
        return judge(kind, tool, args, alwaysAsk, inDir, content, false);
    }

    private CommandJudgement judge(RuleKind kind, String tool, Map<String, ?> args, List<String> alwaysAsk, String inDir, byte[] content,
                                   boolean remembered) {
        List<String> patterns = alwaysAsk == null ? List.of() : alwaysAsk;
        String path = args.get("path") instanceof String s ? s : "";
        String command = args.get("command") instanceof String s ? s : "";
        switch (tool) {
            case REMOTE_PULL:
                return CommandRules.judgePath(PathOp.READ, path, patterns, kind, inDir);
            case REMOTE_PUSH:
                return pushedTo(CommandRules.judgePath(PathOp.WRITE, path, patterns, kind, inDir, content), path, inDir);
            case REMOTE_EXEC: {
                CommandJudgement j = CommandRules.judgeCommand(command, options(kind, patterns, inDir, remembered));
                // 명령이 도는 디렉토리의 패턴도 묻게 한다: 관리자가 표시한 디렉토리의 ls 는 다른 것의 읽기가 아니다. 이유의 part 는 그 패턴이다
                // (명령이 그것을 되풀이하는 자리마다 표시된다).
                List<String> inDirPatterns = new ArrayList<>();
                for (String p : patterns) {
                    if (p != null && !p.isEmpty() && inDir != null && inDir.contains(p) && !command.contains(p)) {
                        inDirPatterns.add(p);
                    }
                }
                if (inDirPatterns.isEmpty()) {
                    return j;
                }
                List<VerdictReason> reasons = new ArrayList<>();
                for (String p : new LinkedHashSet<>(inDirPatterns)) {
                    reasons.add(new VerdictReason(p, Words.say("rule.dirAlwaysAsk", "dir", inDir, "pattern", p), VerdictReason.Source.ALWAYS_ASK));
                }
                reasons.addAll(j.reasons());
                return CommandJudgement.ask(reasons);
            }
            default:
                return CommandRules.judgeCommand(command, options(kind, patterns, null, false));
        }
    }

    private static CommandJudgement pushedTo(CommandJudgement j, String path, String inDir) {
        if (j.verdict() == CommandJudgement.Verdict.AUTO) {
            return j;
        }
        AskKind kind = path.startsWith("/tmp/") ? AskKind.PUSH_TMP
                : inDir != null && !inDir.equals("/") && path.startsWith(inDir.replaceAll("/+$", "") + "/") ? AskKind.PUSH_WORK : AskKind.PUSH;
        return CommandJudgement.ask(j.reasons().stream()
                .map(r -> r.kind() == AskKind.PUSH ? new VerdictReason(r.part(), r.why(), r.source(), kind) : r).toList());
    }

    private Options options(RuleKind kind, List<String> patterns, String cwd, boolean remembered) {
        return new Options(kind, patterns, remembered, cwd, settings.trustedGitOrgs());
    }
}
