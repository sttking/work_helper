package com.daquv.quviagent.commandrule;

import static com.daquv.quviagent.commandrule.VerdictReason.base;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.daquv.quviagent.commandrule.CommandJudgement.AutoBecause;

/**
 * quring 의 기본 규칙 — 데스크톱 앱의 {@code quvi-desktop/src/core/commandRules.ts} 를 Java 로 옮긴 것이다. 입출력 없는 순수 함수다.
 *
 * <p>⚠ 두 벌은 한 파일이 될 수 없어 사례 모음({@code quvi-desktop/contracts/fixtures/command-rules.cases.json})이 행동으로 같게 묶는다 —
 * 한쪽 규칙을 고치면 다른 쪽과 사례 모음을 같은 PR 에서 함께 고친다. 이름·순서·사람이 읽는 말까지 TS 와 같게 두어 나란히 읽히게 한다.
 *
 * <p>⚠ JavaScript 정규식과 Java 정규식은 같은 글자로 다르게 맞는다: {@code $} 는 {@code \z}, {@code \s} 는 {@link #WS}, {@code \b} 는
 * 앞뒤 lookaround 로 옮겼고, 문자를 code point 로 도는 곳과 UTF-16 으로 도는 곳도 TS 를 그대로 따른다.
 */
public final class CommandRules {

    private CommandRules() {
    }

    /**
     * {@code alwaysAsk}: 서버 관리자가 더한 평문 패턴(정규식 아님). {@code remembered}: 사람이 이 대화·이 서버에서 이 문자열 그대로를 다시
     * 묻지 않기로 승인했다. {@code cwd}: 명령이 도는 시작 디렉토리, 모르면 null. {@code trustedGitOrgs}: 배포가 정한 신뢰하는 git 조직 —
     * 한 호스트와 한 owner 꼴이 아닌 값은 아무것도 믿지 않는다.
     */
    public record Options(RuleKind kind, List<String> alwaysAsk, boolean remembered, String cwd, List<String> trustedGitOrgs) {

        public Options {
            alwaysAsk = alwaysAsk == null ? List.of() : alwaysAsk;
            trustedGitOrgs = trustedGitOrgs == null ? List.of() : trustedGitOrgs;
        }
    }

    public enum PathOp {
        READ,
        WRITE,
        LIST
    }

    // ---------------------------------------------------------------- JavaScript 의 글자 부류

    /** JavaScript {@code \s} 의 글자들 — Java 의 {@code \s} 는 ASCII 뿐이다. */
    private static final String WS_CHARS =
            "\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF";
    static final String WS = "[" + WS_CHARS + "]";
    private static final String NOT_WS = "[^" + WS_CHARS + "]";
    private static final Pattern ONE_WS = Pattern.compile(WS);
    private static final String NOT_WORD_BEFORE = "(?<![A-Za-z0-9_])";
    private static final String NOT_WORD_AFTER = "(?![A-Za-z0-9_])";

    private static boolean isJsSpace(char c) {
        return ONE_WS.matcher(String.valueOf(c)).matches();
    }

    private static String jsTrim(String s) {
        int a = 0;
        int b = s.length();
        while (a < b && isJsSpace(s.charAt(a))) {
            a++;
        }
        while (b > a && isJsSpace(s.charAt(b - 1))) {
            b--;
        }
        return s.substring(a, b);
    }

    private static boolean test(Pattern p, String s) {
        return p.matcher(s).find();
    }

    private static String[] codePoints(String s) {
        return s.codePoints().mapToObj(Character::toString).toArray(String[]::new);
    }

    private static boolean invisible(String ch) {
        int type = Character.getType(ch.codePointAt(0));
        return type == Character.CONTROL || type == Character.FORMAT;
    }

    private static String invisiblePart(String ch) {
        return "\\u{" + Integer.toHexString(ch.codePointAt(0)) + "}";
    }

    private static String at(String[] cs, int i) {
        return i >= 0 && i < cs.length ? cs[i] : null;
    }

    private static int indexOf(String[] cs, String s, int from) {
        for (int i = Math.max(from, 0); i < cs.length; i++) {
            if (cs[i].equals(s)) {
                return i;
            }
        }
        return -1;
    }

    private static String join(String[] cs, int from, int to) {
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(from, 0); i < Math.min(to, cs.length); i++) {
            b.append(cs[i]);
        }
        return b.toString();
    }

    private static String slice(String s, int from, int to) {
        int a = Math.min(Math.max(from, 0), s.length());
        int b = Math.min(Math.max(to, 0), s.length());
        return a >= b ? "" : s.substring(a, b);
    }

    private static <T> T last(List<T> list) {
        return list.isEmpty() ? null : list.get(list.size() - 1);
    }

    private static <T> T get(List<T> list, int i) {
        return i >= 0 && i < list.size() ? list.get(i) : null;
    }

    private static <T> T or(T a, T b) {
        return a != null ? a : b;
    }

    @SafeVarargs
    private static List<VerdictReason> concat(List<VerdictReason>... lists) {
        List<VerdictReason> out = new ArrayList<>();
        for (List<VerdictReason> l : lists) {
            out.addAll(l);
        }
        return out;
    }

    private static List<VerdictReason> kinded(AskKind kind, List<VerdictReason> reasons) {
        return reasons.stream().map(r -> r.orKind(kind)).toList();
    }

    /** 같은 part 에 이유를 둘 달지 않는 거절 모음. */
    private static final class Refusals {
        final List<VerdictReason> reasons = new ArrayList<>();
        private final Set<String> seen = new HashSet<>();

        void refuse(String part, String why) {
            if (seen.add(part)) {
                reasons.add(base(part, why).orKind(switch (part) {
                    case "\n" -> AskKind.NEWLINE;
                    case "<", ">" -> AskKind.REDIRECT;
                    case "<<" -> AskKind.HEREDOC;
                    case "$(", "`", "<(", ">(" -> AskKind.SUBSTITUTION;
                    default -> AskKind.SYNTAX;
                }));
            }
        }
    }

    // ---------------------------------------------------------------- 한 단어

    /** 셸이 명령에 넘기는 한 단어 — {@code text} 는 따옴표를 뗀 것, {@code raw} 는 쓴 그대로. 동일성으로 비교한다(TS 의 객체처럼). */
    static class Word {
        String text = "";
        String raw = "";
        /** 따옴표 밖의 {@code * ? [ ]} — 서버가 파일 이름으로 펼칠 수 있다. */
        boolean glob;
    }

    static final class ShellWord extends Word {
        /** 작은따옴표 밖의 {@code $} 확장 — 무엇이 될지는 서버가 정한다. */
        boolean dollar;
        /** 확장이 단어를 시작하거나 따옴표 밖에 있다 — 옵션이 되거나 여러 단어가 될 수 있다. */
        boolean open;
        /** bash 가 펼치는 따옴표 밖의 {@code {…}}. */
        boolean brace;
        /** 이름으로 펼치는 변수들; 규칙이 읽지 않는 꼴({@code ${x:=…}}, {@code ${!x}}, {@code ${x@P}})은 빈 이름. */
        List<String> vars = new ArrayList<>();

        ShellWord withText(String newText) {
            ShellWord w = new ShellWord();
            w.text = newText;
            w.raw = raw;
            w.glob = glob;
            w.dollar = dollar;
            w.open = open;
            w.brace = brace;
            w.vars = vars;
            return w;
        }
    }

    private static final String INVISIBLE_WHY = "보이지 않는 제어 문자가 있어요 — 화면에 보이는 것과 실행되는 것이 다를 수 있어요.";
    private static final String UNCLOSED_WHY = "따옴표가 닫히지 않았어요.";
    private static final String GLOB_WHY =
            "따옴표 없는 와일드카드(* ? [ ])는 서버의 파일 이름으로 펼쳐져요 — 옵션을 따지는 명령이라 이름이 옵션이 될 수 있어 물어봐요.";

    // ---------------------------------------------------------------- getopt 처럼 옵션 읽기

    /** {@code --name} 또는 {@code --name=value} → {@code name}; 맨 {@code --} 를 비롯해 그 밖은 null. */
    static String longName(String w) {
        if (!w.startsWith("--") || w.length() == 2) {
            return null;
        }
        int eq = w.indexOf('=');
        return w.substring(2, eq < 0 ? w.length() : eq);
    }

    // GNU getopt_long 과 git 은 긴 옵션의 모호하지 않은 앞부분을 받는다(--out=x 는 --output=x) — 금지된 이름의 앞부분도 그 이름이다.
    static boolean namesOneOf(String name, Collection<String> names) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        for (String f : names) {
            if (f.startsWith(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 한 대시 묶음({@code -rn})의 글자들, 값을 받는 첫 글자까지 — 그 뒤는 그 값이다. 묶음이 아닌 단어는 null({@code -} 혼자는 파일이다).
     */
    static List<String> shortLetters(String w, String value, String optional) {
        if (!w.startsWith("-") || w.startsWith("--") || w.length() == 1) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String c : codePoints(w.substring(1))) {
            out.add(c);
            if (value.contains(c) || optional.contains(c)) {
                break;
            }
        }
        return out;
    }

    static List<String> shortLetters(String w) {
        return shortLetters(w, "", "");
    }

    /** {@code value}: 값을 받는 짧은 글자, {@code optional}: 값을 붙여서만 받는 글자, {@code longValue}: {@code =} 없이 다음 단어를 값으로 받는 긴 옵션. */
    record OptionShape(String value, String optional, List<String> longValue) {
    }

    // 모르는 값 옵션은 그 값을 positional 로 보이게 한다 — 더 묻기만 하지 덜 묻지는 않는다.
    static <W extends Word> List<W> positionals(List<W> args, OptionShape shape) {
        List<W> out = new ArrayList<>();
        boolean ended = false;
        for (int i = 0; i < args.size(); i++) {
            String w = args.get(i).text;
            if (ended || w.equals("-") || !w.startsWith("-")) {
                out.add(args.get(i));
                continue;
            }
            if (w.equals("--")) {
                ended = true;
                continue;
            }
            String lng = longName(w);
            if (lng != null) {
                if (!w.contains("=") && namesOneOf(lng, shape.longValue())) {
                    i++;
                }
                continue;
            }
            List<String> letters = shortLetters(w, shape.value(), shape.optional());
            String lastLetter = last(letters);
            // 묶음 끝의 값 받는 글자는 다음 단어를 받는다.
            if (shape.value().contains(lastLetter) && letters.size() == w.length() - 1) {
                i++;
            }
        }
        return out;
    }

    /** {@code words}: 정확히 그 단어(find 의 action). */
    record Forbidden(String shortLetters, List<String> longNames, List<String> words) {
        static Forbidden of(String shortLetters, String... longNames) {
            return new Forbidden(shortLetters, List.of(longNames), List.of());
        }
    }

    // 단어마다 따로 읽는다 — 다른 옵션의 값인 단어도 읽으므로 모델링하지 않은 옵션 뒤에 금지된 이름이 숨지 못한다.
    static List<String> forbiddenParts(List<? extends Word> args, Forbidden f, String value, String optional) {
        List<String> out = new ArrayList<>();
        for (Word a : args) {
            String w = a.text;
            if (f.words().contains(w)) {
                out.add(w);
                continue;
            }
            String lng = longName(w);
            if (lng != null) {
                if (namesOneOf(lng, f.longNames())) {
                    out.add(w);
                }
                continue;
            }
            List<String> letters = shortLetters(w, value, optional);
            if (letters != null && letters.stream().anyMatch(c -> f.shortLetters().contains(c))) {
                out.add(w);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- 정해진 목록

    @FunctionalInterface
    interface Check {
        List<VerdictReason> check(List<? extends Word> args);
    }

    /**
     * 목록의 명령 하나. {@code constrained}: 인자의 옵션을 따지므로 따옴표 없는 와일드카드는 묻는다 — 셸이 서버의 파일 이름으로 펼쳐
     * {@code -delete}·{@code --output=x} 같은 이름이 문자열에 없는 옵션이 된다.
     */
    record CommandRule(String note, boolean constrained, Check check) {
    }

    private static CommandRule plain() {
        return new CommandRule("any arguments — it only reads", false, args -> List.of());
    }

    private static CommandRule forbidding(String name, String note, Forbidden f, String value, String optional) {
        return new CommandRule(note, true, args -> forbiddenParts(args, f, value, optional).stream()
                .map(p -> base(p, name + " 의 이 옵션(" + p + ")은 파일을 쓰거나 다른 프로그램을 실행할 수 있어요."))
                .toList());
    }

    private static CommandRule forbidding(String name, String note, Forbidden f) {
        return forbidding(name, note, f, "", "");
    }

    @FunctionalInterface
    interface SubCheck {
        List<VerdictReason> check(String sub, List<? extends Word> args);
    }

    /** 첫 인자가 {@code allowed} 의 하위 명령인 명령 — 그 앞의 옵션은 어느 하위 명령인지 바꿀 수 있어 두지 않는다. */
    private static Check subcommand(String name, List<String> allowed, SubCheck rest) {
        return args -> {
            Word first = get(args, 0);
            if (first == null) {
                return List.of(base(name, name + " 는 읽기 전용 하위 명령(" + String.join(", ", allowed) + ")과 함께일 때만 바로 실행해요."));
            }
            if (first.text.startsWith("-")) {
                return List.of(base(first.text,
                        name + " 의 하위 명령 앞에 옵션(" + first.text + ")이 있어요 — 실행되는 하위 명령이 바뀔 수 있어요."));
            }
            if (!allowed.contains(first.text)) {
                return List.of(base(first.text,
                        name + " " + first.text + " 는 바로 실행하는 읽기 전용 하위 명령(" + String.join(", ", allowed) + ")이 아니에요."));
            }
            return rest.check(first.text, args.subList(1, args.size()));
        };
    }

    private static Check subcommand(String name, List<String> allowed) {
        return subcommand(name, allowed, (sub, args) -> List.of());
    }

    private static final List<String> GIT_READS = List.of("status", "log", "diff", "show", "rev-parse", "ls-files", "describe");
    private static final List<String> GIT_BRANCH_FLAGS = List.of("-a", "-r", "-v", "-vv", "--list", "--all", "--remotes", "--show-current");
    private static final List<String> SYSTEMCTL_READS =
            List.of("status", "is-active", "is-enabled", "is-failed", "list-units", "list-timers", "show", "cat");
    /** systemctl 의 하위 명령 앞에 둘 수 있는 값 없는 옵션(getopt 는 첫 non-option 을 하위 명령으로 본다). */
    private static final List<String> SYSTEMCTL_LEADING =
            List.of("--user", "--system", "--no-pager", "--full", "-l", "--all", "-a", "--no-legend", "-q", "--quiet", "--plain");
    private static final List<String> DOCKER_READS = List.of("ps", "images", "logs", "inspect");
    private static final List<String> JOURNALCTL_WRITES = List.of("vacuum-size", "vacuum-files", "vacuum-time", "rotate", "flush",
            "sync", "relinquish-var", "smart-relinquish-var", "setup-keys", "update-catalog", "cursor-file");
    private static final List<String> FIND_ACTIONS =
            List.of("-exec", "-execdir", "-ok", "-okdir", "-delete", "-fprint", "-fprint0", "-fprintf", "-fls");

    /** 하위 명령 뒤에 써도 systemctl 이 그 서버로 ssh 접속하는 옵션. */
    private static List<VerdictReason> systemctlHost(List<? extends Word> args) {
        return forbiddenParts(args, Forbidden.of("H", "host"), "tpPsnoMH", "").stream()
                .map(p -> base(p, "systemctl 의 이 옵션(" + p + ")은 다른 서버에 접속해요."))
                .toList();
    }

    private static final CommandRule SYSTEMCTL = new CommandRule(
            "subcommand one of " + String.join(" ", SYSTEMCTL_READS) + " (no -H/--host); before it only " + String.join(" ", SYSTEMCTL_LEADING),
            true,
            args -> {
                int i = 0;
                while (i < args.size() && SYSTEMCTL_LEADING.contains(args.get(i).text)) {
                    i++;
                }
                return subcommand("systemctl", SYSTEMCTL_READS, (sub, rest) -> systemctlHost(rest)).check(args.subList(i, args.size()));
            });

    private static final List<String> GIT_ALLOWED = concatStrings(GIT_READS, List.of("branch"));

    private static final CommandRule GIT = new CommandRule(
            "subcommand one of " + String.join(" ", GIT_READS) + " (no --output), or branch with only "
                    + String.join(" ", GIT_BRANCH_FLAGS) + "; no global option before the subcommand (-c, --exec-path, …)",
            true,
            subcommand("git", GIT_ALLOWED, (sub, rest) -> {
                if (sub.equals("branch")) {
                    return rest.stream()
                            .filter(a -> !GIT_BRANCH_FLAGS.contains(a.text))
                            .map(a -> base(a.text, "git branch 는 목록을 보는 옵션(" + String.join(" ", GIT_BRANCH_FLAGS)
                                    + ")만 바로 실행해요 — " + a.text + " 는 브랜치를 만들거나 바꿀 수 있어요."))
                            .toList();
                }
                return forbiddenParts(rest, Forbidden.of("", "output"), "", "").stream()
                        .map(p -> base(p, "git 의 " + p + " 는 결과를 파일로 써요."))
                        .toList();
            }));

    private static final CommandRule DOCKER = new CommandRule(
            "subcommand one of " + String.join(" ", DOCKER_READS) + ", or stats with --no-stream; no option before the subcommand",
            true,
            subcommand("docker", concatStrings(DOCKER_READS, List.of("stats")), (sub, rest) ->
                    sub.equals("stats") && rest.stream().noneMatch(a -> a.text.equals("--no-stream"))
                            ? List.of(base("stats", "docker stats 는 --no-stream 과 함께일 때만 바로 실행해요 — 없으면 끝나지 않아요."))
                            : List.of()));

    private static final CommandRule TOP = new CommandRule("only with -b (batch mode)", true, args ->
            args.stream().anyMatch(a -> or(shortLetters(a.text, "dnopuUEe", "w"), List.<String>of()).contains("b"))
                    ? List.of()
                    : List.of(base("top", "top 은 -b(배치 모드)와 함께일 때만 바로 실행해요.")));

    private static final CommandRule UNIQ = new CommandRule("at most one file (a second one is its output)", true, args -> {
        List<? extends Word> pos = positionals(args, new OptionShape("fsw", "", List.of("skip-fields", "skip-chars", "check-chars")));
        return pos.stream().skip(1)
                .map(a -> base(a.text, "uniq 의 두 번째 파일(" + a.text + ")은 결과를 써 넣을 파일이에요."))
                .toList();
    });

    private static final CommandRule DATE = new CommandRule("no -s/--set, and no argument but a +FORMAT", true, args -> concat(
            forbiddenParts(args, Forbidden.of("s", "set"), "dfr", "I").stream()
                    .map(p -> base(p, "date 의 " + p + " 는 시계를 바꿔요."))
                    .toList(),
            positionals(args, new OptionShape("dfr", "I", List.of("date", "file", "reference"))).stream()
                    .filter(a -> !a.text.startsWith("+"))
                    .map(a -> base(a.text, "date 에 시각(" + a.text + ")을 주면 시계를 바꿔요."))
                    .toList()));

    private static final CommandRule HOSTNAME = new CommandRule("no name, no -F/--file, no -b/--boot", true, args -> concat(
            forbiddenParts(args, Forbidden.of("Fb", "file", "boot"), "F", "").stream()
                    .map(p -> base(p, "hostname 의 " + p + " 는 호스트 이름을 바꿔요."))
                    .toList(),
            positionals(args, new OptionShape("F", "", List.of("file"))).stream()
                    .map(a -> base(a.text, "hostname 에 이름(" + a.text + ")을 주면 호스트 이름을 바꿔요."))
                    .toList()));

    /** {@code -e}/{@code --expression} 의 값들, 없으면 첫 positional — sed 가 돌리는 스크립트. */
    static List<String> sedScripts(List<? extends Word> args) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            String w = args.get(i).text;
            String lng = longName(w);
            if (lng != null) {
                if (namesOneOf(lng, List.of("expression"))) {
                    if (w.contains("=")) {
                        out.add(w.substring(w.indexOf('=') + 1));
                    } else {
                        Word next = get(args, ++i);
                        out.add(next != null ? next.text : "");
                    }
                }
                continue;
            }
            List<String> letters = shortLetters(w, "efl", "i");
            if (letters == null) {
                continue;
            }
            if (last(letters).equals("e")) {
                String rest = w.substring(1 + letters.size());
                if (!rest.isEmpty()) {
                    out.add(rest);
                } else {
                    Word next = get(args, ++i);
                    out.add(next != null ? next.text : "");
                }
            } else if ("fl".contains(last(letters)) && w.length() == letters.size() + 1) {
                i++;
            }
        }
        if (!out.isEmpty()) {
            return out;
        }
        Word first = get(positionals(args, new OptionShape("efl", "i", List.of("expression", "file", "line-length"))), 0);
        return first == null ? List.of() : List.of(first.text);
    }

    /** sed 스크립트의 {@code w}·{@code W}·{@code e} 명령, 또는 {@code s} 명령의 {@code w}/{@code e} 플래그 — 파일을 쓰거나 실행한다. */
    private static final Pattern SED_WRITE_OR_RUN =
            Pattern.compile("(^|[" + WS_CHARS + ";{}!0-9$,/gpIiMm])[wWe](" + WS + "|\\z|;|})");

    private enum SedReads {
        READS, WRITES_OR_RUNS, UNREAD
    }

    /**
     * sed 스크립트를 명령마다 읽는다 — {@code s} 의 구분자는 아무 글자나 되고, {@code w}·{@code e} 는 뒤에 빈칸 없이도 파일이나 명령을 받으므로
     * 글자 모양만으로는 가려지지 않는다. 규칙이 읽지 못하는 모양은 {@code UNREAD} 다.
     */
    static SedReads sedReads(String s) {
        int n = s.length();
        int i = 0;
        while (true) {
            while (i < n && " \t\n;".indexOf(s.charAt(i)) >= 0) {
                i++;
            }
            // 주소: 숫자·$·/정규식/·\c정규식c, 쉼표와 범위, 그 뒤의 !.
            while (i < n && "0123456789$~+,! \t/\\".indexOf(s.charAt(i)) >= 0) {
                char c = s.charAt(i++);
                if (c == '/' || c == '\\') {
                    if (c == '\\' && i == n) {
                        return SedReads.UNREAD;
                    }
                    i = sedPast(s, c == '/' ? i : i + 1, c == '/' ? c : s.charAt(i));
                    if (i < 0) {
                        return SedReads.UNREAD;
                    }
                    while (i < n && (s.charAt(i) == 'I' || s.charAt(i) == 'M')) {
                        i++;
                    }
                }
            }
            if (i == n) {
                return SedReads.READS;
            }
            char cmd = s.charAt(i++);
            if ("wWe".indexOf(cmd) >= 0) {
                return SedReads.WRITES_OR_RUNS;
            }
            if (cmd == '{') {
                continue;
            }
            if ("#aicrR".indexOf(cmd) >= 0) {
                // 줄 끝까지가 그 명령의 글이나 파일 이름이다. a·i·c 의 글만 역슬래시로 다음 줄에 이어진다.
                while (i < n && s.charAt(i) != '\n') {
                    i += s.charAt(i) == '\\' && "aic".indexOf(cmd) >= 0 ? 2 : 1;
                }
                i = Math.min(i, n);
                continue;
            }
            if (cmd == 's' || cmd == 'y') {
                if (i == n || s.charAt(i) == '\n' || s.charAt(i) == '\\') {
                    return SedReads.UNREAD;
                }
                char d = s.charAt(i);
                i = sedPast(s, i + 1, d);
                i = i < 0 ? i : sedPast(s, i, d);
                if (i < 0) {
                    return SedReads.UNREAD;
                }
                while (cmd == 's' && i < n && "gpiImM0123456789we \t".indexOf(s.charAt(i)) >= 0) {
                    if (s.charAt(i) == 'w' || s.charAt(i) == 'e') {
                        return SedReads.WRITES_OR_RUNS;
                    }
                    i++;
                }
            } else if (":btT".indexOf(cmd) >= 0) {
                while (i < n && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
                    i++;
                }
                while (i < n && " \t\n;".indexOf(s.charAt(i)) < 0) {
                    i++;
                }
            } else if ("qQlL".indexOf(cmd) >= 0) {
                while (i < n && "0123456789 \t".indexOf(s.charAt(i)) >= 0) {
                    i++;
                }
            } else if ("}=dDgGhHnNpPxzF".indexOf(cmd) < 0) {
                return SedReads.UNREAD;
            }
            while (i < n && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
                i++;
            }
            if (i < n && "\n;}#".indexOf(s.charAt(i)) < 0) {
                return SedReads.UNREAD;
            }
        }
    }

    // from 부터 역슬래시가 앞서지 않은 첫 d 의 다음 자리, 없으면 -1.
    private static int sedPast(String s, int from, char d) {
        for (int i = from; i < s.length(); i++) {
            if (s.charAt(i) == '\\') {
                i++;
            } else if (s.charAt(i) == d) {
                return i + 1;
            }
        }
        return -1;
    }

    private static final CommandRule SED = new CommandRule(
            "no -i/--in-place, no -f/--file, and no w, W or e in the script (unless --sandbox)", true, args -> {
                List<VerdictReason> out = new ArrayList<>(forbiddenParts(args, Forbidden.of("if", "in-place", "file"), "efl", "i")
                        .stream()
                        .map(p -> base(p, "sed 의 " + p + " 는 파일을 고쳐 쓰거나, 화면에 없는 스크립트를 실행해요."))
                        .toList());
                if (args.stream().anyMatch(a -> namesOneOf(or(longName(a.text), ""), List.of("sandbox")))) {
                    return out;
                }
                for (String script : sedScripts(args)) {
                    SedReads reads = sedReads(script);
                    // 셸이 펼치는 것이 있으면 그 글은 아직 sed 의 문법이 아니어도 된다.
                    if (reads == SedReads.WRITES_OR_RUNS || (reads == SedReads.UNREAD && out.isEmpty() && args.stream().noneMatch(a -> a instanceof ShellWord w && w.dollar)) || test(SED_WRITE_OR_RUN, script)) {
                        out.add(base(script, "sed 스크립트의 w · W · e 는 파일을 쓰거나 명령을 실행해요."));
                    }
                }
                return out;
            });

    /** awk 프로그램을 읽기 이상으로 만드는 것: 실행하는 명령, 명령에서 읽는 줄, 쓰는 파일, 환경. */
    private static final Pattern AWK_RUNS = Pattern.compile("system|getline|[|>]|ENVIRON|@load|@include|@" + WS + "*[A-Za-z_][A-Za-z0-9_]*" + WS + "*\\(");

    private static CommandRule awk(String name) {
        return new CommandRule("no -f/--file, -i/--include, -l/--load, -E/--exec, "
                + "-o/--pretty-print, -p/--profile, -d/--dump-variables, -D/--debug, -W; no system, getline, | , > or ENVIRON in the program",
                true, args -> {
                    List<VerdictReason> out = new ArrayList<>(
                            forbiddenParts(args, Forbidden.of("fiEl", "file", "include", "load", "exec"), "fFvilEW", "opdD").stream()
                                    .map(p -> base(p, name + " 의 " + p + " 는 화면에 없는 프로그램을 읽어 실행해요."))
                                    .toList());
                    // -o·-p·-d 는 파일을 쓰고, -D 는 디버거를 띄우고, -W 는 뒤에 적은 긴 옵션이 된다(-W profile=x 는 --profile=x).
                    forbiddenParts(args, Forbidden.of("opdDW", "pretty-print", "profile", "dump-variables", "debug"), "fFvilEeW", "opdD")
                            .forEach(p -> out.add(base(p, name + " 의 이 옵션(" + p + ")은 파일을 쓰거나 다른 프로그램을 실행할 수 있어요.")));
                    for (Word a : args) {
                        Matcher m = AWK_RUNS.matcher(a.text);
                        if (m.find()) {
                            out.add(base(m.group(), name + " 프로그램의 " + m.group() + " 는 명령을 실행하거나 파일을 쓰거나 환경 변수를 읽어요."));
                        }
                    }
                    return out;
                });
    }

    private static final Pattern JQ_ENV = Pattern.compile(NOT_WORD_BEFORE + "env" + NOT_WORD_AFTER + "|\\$ENV");

    private static final CommandRule JQ = new CommandRule("no -f/--from-file, and nothing that reads the environment (env, $ENV)", true,
            args -> concat(
                    forbiddenParts(args, Forbidden.of("f", "from-file"), "fL", "").stream()
                            .map(p -> base(p, "jq 의 " + p + " 는 화면에 없는 프로그램을 읽어요."))
                            .toList(),
                    args.stream().filter(a -> test(JQ_ENV, a.text))
                            .map(a -> base(a.text, "jq 의 env · $ENV 는 환경 변수(비밀값이 있을 수 있어요)를 읽어요."))
                            .toList()));

    /**
     * ⚠ 묻지 않고 실행하는 유일한 명령들 — 각각 인자의 제약과 함께. 이름은 키와 정확히 같아야 한다({@code /bin/ls} 는 묻는다). 여기에
     * 명령을 더하는 것은 그 자체로 검토받는 코드 변경이고, 서버·대화·설정 무엇도 넓히지 못한다. 긴 옵션은 앞부분으로 맞는다.
     */
    static final Map<String, CommandRule> READ_ONLY_COMMANDS = readOnlyCommands();

    /** 읽기 전용 목록의 명령 이름, 목록의 차례로 — 서버 화면이 보이는 읽을거리이지 판정이 아니다. */
    public static List<String> readOnlyCommandNames() {
        return Stream.concat(READ_ONLY_COMMANDS.keySet().stream(), SHOWS_IN_PART.keySet().stream()).toList();
    }

    private static Map<String, CommandRule> readOnlyCommands() {
        Map<String, CommandRule> m = new LinkedHashMap<>();
        for (String n : List.of("ls", "cat", "head", "tail", "wc", "stat", "du", "df", "free", "uptime", "whoami", "id", "uname", "pwd",
                "ps", "pgrep")) {
            m.put(n, plain());
        }
        for (String n : List.of("realpath", "readlink", "basename", "dirname", "md5sum", "sha1sum", "sha256sum", "cmp", "diff", "cut",
                "grep", "egrep", "fgrep")) {
            m.put(n, plain());
        }
        for (String n : List.of("cd", "echo", "tr", "paste")) {
            m.put(n, plain());
        }
        m.put("sed", SED);
        for (String n : List.of("awk", "gawk", "mawk", "nawk")) {
            m.put(n, awk(n));
        }
        m.put("jq", JQ);
        m.put("file", forbidding("file", "no -C/--compile", Forbidden.of("C", "compile"), "eFfmP", ""));
        m.put("tree", forbidding("tree", "no -o, no -R", Forbidden.of("oR")));
        m.put("sort", forbidding("sort", "no -o/--output, no --compress-program", Forbidden.of("o", "output", "compress-program"),
                "ktoST", ""));
        m.put("rg", forbidding("rg", "no --pre/--pre-glob, no --hostname-bin", Forbidden.of("", "pre", "pre-glob", "hostname-bin")));
        m.put("find", forbidding("find", "none of " + String.join(" ", FIND_ACTIONS), new Forbidden("", List.of(), FIND_ACTIONS)));
        m.put("journalctl", forbidding("journalctl",
                "none of " + JOURNALCTL_WRITES.stream().map(n -> "--" + n).collect(Collectors.joining(" ")),
                new Forbidden("", JOURNALCTL_WRITES, List.of())));
        m.put("uniq", UNIQ);
        m.put("date", DATE);
        m.put("hostname", HOSTNAME);
        m.put("top", TOP);
        m.put("systemctl", SYSTEMCTL);
        m.put("git", GIT);
        m.put("docker", DOCKER);
        return Collections.unmodifiableMap(m);
    }

    @FunctionalInterface
    private interface OptionValue {
        boolean shows(String option, String value);
    }

    /** openssl 의 단어를 하나씩: 홀로 서는 옵션, 값을 받는 옵션, 그 밖은 없다. */
    private static List<VerdictReason> opensslOptions(String sub, List<? extends Word> args, Pattern alone, Pattern valued, OptionValue value) {
        List<VerdictReason> out = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            String w = args.get(i).text;
            if (test(alone, w)) {
                continue;
            }
            Word v = test(valued, w) ? get(args, ++i) : null;
            if (v == null || !value.shows(w, v.text)) {
                out.add(base(v == null ? w : v.text, "openssl " + sub + " 에서 화면에 보여 주기만 하는 옵션이 아니에요."));
            }
        }
        return out;
    }

    private static final Pattern VERSION_ALONE = Pattern.compile("^-[abdefopv]\\z");
    private static final Pattern NEVER = Pattern.compile("^\\z");
    private static final Pattern X509_ALONE = Pattern.compile("^-(noout|text|subject|issuer|dates|startdate|enddate|serial|fingerprint|sha1|"
            + "sha256|sha384|sha512|md5|pubkey|modulus|purpose|email|ocsp_uri|hash|subject_hash|issuer_hash)\\z");
    private static final Pattern X509_VALUED =
            Pattern.compile("^-(in|inform|nameopt|certopt|ext|checkend|checkhost|checkemail|checkip)\\z");
    private static final Pattern S_CLIENT_ALONE = Pattern.compile(
            "^-(showcerts|status|brief|verify_return_error|tls1|tls1_1|tls1_2|tls1_3|no_tls1|no_tls1_1|no_tls1_2|no_tls1_3|4|6)\\z");
    private static final Pattern S_CLIENT_VALUED = Pattern.compile(
            "^-(connect|servername|alpn|starttls|verify|verify_hostname|CAfile|CApath|cipher|ciphersuites)\\z");
    private static final Pattern LOCAL_PORT = Pattern.compile("^(localhost|127\\.0\\.0\\.1|\\[::1\\]):[0-9]+\\z");
    private static final Pattern URI = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:");

    private static final CommandRule OPENSSL = new CommandRule(
            "version, x509 with -noout, or s_client to localhost, each with only the options that show something", true,
            subcommand("openssl", List.of("version", "x509", "s_client"), (sub, rest) -> {
                if (sub.equals("version")) {
                    return opensslOptions(sub, rest, VERSION_ALONE, NEVER, (o, v) -> false);
                }
                if (sub.equals("x509")) {
                    // URI 처럼 생긴 파일 이름은 store 나 엔진으로 열린다.
                    List<VerdictReason> out =
                            opensslOptions(sub, rest, X509_ALONE, X509_VALUED, (o, v) -> !o.equals("-in") || !test(URI, v));
                    return rest.stream().anyMatch(a -> a.text.equals("-noout")) ? out
                            : concat(out, List.of(base("x509", "openssl x509 는 -noout 과 함께일 때만 바로 실행해요.")));
                }
                List<VerdictReason> out = opensslOptions(sub, rest, S_CLIENT_ALONE, S_CLIENT_VALUED,
                        (o, v) -> !o.equals("-connect") || test(LOCAL_PORT, v));
                return rest.stream().anyMatch(a -> a.text.equals("-connect")) ? out
                        : concat(out, List.of(base("s_client", "openssl s_client 는 -connect 로 그 서버 자신(localhost)을 적었을 때만 바로 실행해요.")));
            }));

    private static final CommandRule SSH_KEYGEN = new CommandRule("only -l, with -f, -E and -v", true, args -> {
        List<VerdictReason> out = new ArrayList<>();
        boolean shows = false;
        for (int i = 0; i < args.size(); i++) {
            String w = args.get(i).text;
            List<String> letters = shortLetters(w, "fE", "");
            if (letters == null || letters.stream().anyMatch(c -> !"lvfE".contains(c))) {
                out.add(base(w, "ssh-keygen 은 지문을 보는 옵션(-l, -f, -E, -v)만 바로 실행해요 — " + w + " 는 열쇠를 만들거나 바꿀 수 있어요."));
                continue;
            }
            shows |= letters.contains("l");
            if ("fE".contains(last(letters)) && w.length() == letters.size() + 1) {
                i++;
            }
        }
        return shows ? out : concat(out, List.of(base("ssh-keygen", "ssh-keygen 은 -l(지문 보기)과 함께일 때만 바로 실행해요.")));
    });

    private static final Pattern LOOKS_UP = Pattern.compile("^-[vV]\\z");

    /**
     * 쓰임 가운데 일부만 보여 주기만 하는 명령 — 그 쓰임의 허용 목록으로. 읽기로 된 줄만 본다: 사내 박스는 같은 이름을 묻는 목록으로 판정한다.
     */
    private static final Map<String, CommandRule> SHOWS_IN_PART = showsInPart();

    private static Map<String, CommandRule> showsInPart() {
        Map<String, CommandRule> m = new LinkedHashMap<>();
        m.put("command", new CommandRule("only -v or -V", true, args ->
                !args.isEmpty() && test(LOOKS_UP, args.get(0).text) && args.stream().skip(1).noneMatch(a -> a.text.startsWith("-"))
                        ? List.of() : List.of(base("command", "command 는 -v(어디에 있는지 보기)와 함께일 때만 바로 실행해요."))));
        m.put("ss", forbidding("ss", "no -K/--kill, no -D/--diag", Forbidden.of("KD", "kill", "diag"), "fAFN", ""));
        m.put("ssh-keygen", SSH_KEYGEN);
        m.put("openssl", OPENSSL);
        return Collections.unmodifiableMap(m);
    }

    static List<VerdictReason> oncePerPart(List<VerdictReason> reasons) {
        Set<String> seen = new HashSet<>();
        List<VerdictReason> out = new ArrayList<>();
        for (VerdictReason r : reasons) {
            if (seen.add(r.part())) {
                out.add(r);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- 사내 박스: 묻는 목록

    /**
     * {@code op}: 앞에 쓴 descriptor 를 포함한 연산자({@code 2>}, {@code >>}, {@code &>}, {@code <<} …). {@code body}:
     * 아무것도 펼쳐지지 않는 here-document 의 본문, 아니면 null.
     */
    static final class Redirect {
        final String op;
        ShellWord target;
        String body;

        Redirect(String op) {
            this.op = op;
        }
    }

    static final class SimpleCommand {
        final List<ShellWord> words = new ArrayList<>();
        final List<Redirect> redirects = new ArrayList<>();
        /** 곧바로 파이프로 이어 준 단순 명령 하나; 묶음이거나 없으면 null. */
        SimpleCommand fedBy;
        /** 바로 앞에서 묶음을 닫은 {@code }} 나 {@code )} — 단어 없는 리다이렉션은 그 묶음의 것이다; 없으면 null. */
        String closes;
    }

    /** 성공이면 {@code reasons} 가 null 이다. */
    record ShellRead(List<SimpleCommand> commands, List<String> substitutions, boolean background, List<VerdictReason> reasons) {
        boolean ok() {
            return reasons == null;
        }
    }

    private static final String SUBST_WHY = "명령 치환($( ) · `)이 있어요 — 안의 명령이 먼저 실행되고, 규칙은 그 결과를 읽지 못해요.";
    private static final String PROC_SUBST_WHY = "프로세스 치환(<( ) · >( ))이 있어요 — 안의 명령이 따로 실행돼요.";
    private static final String HEREDOC_OPEN_WHY = "여러 줄 입력(<<)이 끝나지 않았어요 — 끝을 알리는 줄이 없어요.";
    private static final String HEREDOC_IN_SUBST_WHY = "여러 줄 입력(<<)이 걸린 줄의 명령 치환이 여러 줄이에요 — 내용이 어디서 시작하는지 규칙이 읽지 않아요.";
    private static final String TRAILING_BACKSLASH_WHY = "명령이 역슬래시(\\)로 끝나요.";
    private static final String EXPANDS_WHY = "변수 · 와일드카드 · 중괄호가 펼쳐지는 인자예요 — 옵션을 따지는 명령이라, 서버에서 다른 옵션이 될 수 있어 물어봐요.";
    private static final String NAME_EXPANDS_WHY = "실행할 명령의 이름이 변수나 와일드카드로 정해져요 — 무엇이 실행될지 규칙이 읽지 못해요.";
    private static final String ENV_PREFIX_WHY = "명령 앞에 환경 변수 설정(이름=값)이 있어요 — 명령이 다르게 동작할 수 있어요.";
    private static final String WRITE_REDIRECT_WHY = "출력을 파일로 쓰는 리다이렉션이에요 — 있던 파일은 덮어써져요.";
    private static final String DEEP_WHY = "명령이 너무 여러 겹으로 감싸여 있어요.";

    private static final String BACKGROUND_WHY = "백그라운드 실행(&)이 있어요 — 결과를 돌려준 뒤에도 서버에서 계속 돌아요.";
    private static final String STRAY_BRACE_WHY = "명령 자리가 아닌 곳에 중괄호({ })가 홀로 있어요 — 어디까지가 한 명령인지 규칙이 읽지 않아요.";
    private static final String OLD_ARITHMETIC_WHY = "옛 산술 확장($[ ])이 있어요 — 안의 이름이 명령을 실행할 수 있어요.";
    private static final String ANSI_QUOTE_WHY = "$'…' 안의 \\' 는 셸마다 다르게 읽어요 — 따옴표가 어디서 끝나는지 규칙이 정하지 않아요.";
    /** 묶음을 여는 {@code {} 앞에 올 수 있는 것. */
    private static final Set<String> BEFORE_GROUP = Set.of("!", "if", "then", "else", "elif", "do", "while", "until", "time", "coproc", "-p");

    private static final Pattern NAME_OR_BRACE = Pattern.compile("[A-Za-z_{]");
    /** {@code $x}, {@code ${x}}, 또는 쓴 그대로의 앞뒤를 뗀 {@code ${x}}({@code ${x#pre}}, {@code ${x%.log}}). */
    private static final Pattern NAMED_EXPANSION = Pattern.compile(
            "^\\$(?:([A-Za-z_][A-Za-z0-9_]*)|\\{([A-Za-z_][A-Za-z0-9_]*)(?:(?:##?|%%?)[^$`'\"\\\\{}]*)?\\})");

    /** {@code cs[i]} 의 {@code $} 가 펼치는 변수: 이름이 없는 것({@code $?}, {@code $1}, {@code $'…'})은 null, 규칙이 읽지 않는 꼴은 빈 이름. */
    private static String expandedName(String[] cs, int i) {
        String next = at(cs, i + 1);
        if (next == null || !test(NAME_OR_BRACE, next)) {
            return null;
        }
        Matcher m = NAMED_EXPANSION.matcher(join(cs, i, i + 200));
        return !m.find() ? "" : or(m.group(1), m.group(2));
    }

    private static final Pattern PARAM_START = Pattern.compile("[A-Za-z_0-9@*#?!$-]");

    private static boolean isParamStart(String c) {
        return c != null && test(PARAM_START, c);
    }

    private static final Pattern BRACE_LIST = Pattern.compile(",|\\.\\.");

    /**
     * 쓴 그대로의 단어에 bash 가 펼치는 중괄호가 있는가: 따옴표 밖의 {@code ,} 나 {@code ..} 를 품은 {@code {…}}. 따라가지 못하는 것(닫히지
     * 않은 따옴표, 끝없는 {@code ${}·{@code $(})이 있으면 true.
     */
    static boolean bracesExpand(String raw) {
        String[] cs = codePoints(raw);
        StringBuilder shape = new StringBuilder();
        for (int i = 0; i < cs.length; i++) {
            String ch = cs[i];
            int end;
            if (ch.equals("\\")) {
                end = i + 1;
            } else if (ch.equals("'")) {
                end = indexOf(cs, "'", i + 1);
            } else if (ch.equals("\"")) {
                end = i + 1;
                while (end < cs.length && !cs[end].equals("\"")) {
                    end += cs[end].equals("\\") ? 2 : 1;
                }
                if (end >= cs.length) {
                    end = -1;
                }
            } else if (ch.equals("$") && "{".equals(at(cs, i + 1))) {
                end = indexOf(cs, "}", i);
            } else if (ch.equals("$") && "(".equals(at(cs, i + 1))) {
                return true;
            } else {
                shape.append(ch);
                continue;
            }
            if (end < 0) {
                return true;
            }
            shape.append('_');
            i = end;
        }
        String s = shape.toString();
        List<Integer> open = new ArrayList<>();
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '{') {
                open.add(i);
            } else if (s.charAt(i) == '}' && !open.isEmpty()
                    && test(BRACE_LIST, slice(s, open.remove(open.size() - 1) + 1, i))) {
                return true;
            }
        }
        return false;
    }

    private static final Pattern CASE_WORD = Pattern.compile("(^|[" + WS_CHARS + ";&|(])case(?=[" + WS_CHARS + ";&|)]|\\z)");

    /**
     * 지금 판정하는 사내 서버의 줄 전체. null 이면 — 고객 서버의 줄, 읽기 전용 목록, 스크립트의 내용 — 따옴표 속에 다른 치환이나 backquote 를 품지 않은
     * {@code $(…)} 만 읽는다.
     */
    private static final ThreadLocal<String> BOX_LINE = new ThreadLocal<>();

    private static <T> T readingBoxLine(String line, Supplier<T> run) {
        String outer = BOX_LINE.get();
        BOX_LINE.set(line);
        try {
            return run.get();
        } finally {
            if (outer == null) {
                BOX_LINE.remove();
            } else {
                BOX_LINE.set(outer);
            }
        }
    }

    private static final int MAX_NESTED = 8;

    private static boolean substitutes(String[] cs, int i) {
        return cs[i].equals("`") || (cs[i].equals("$") && "(".equals(at(cs, i + 1)));
    }

    /**
     * 명령·프로세스 치환의 닫는 괄호, {@code cs[start]} 가 그 코드의 첫 글자 — 규칙이 확실히 끊지 못하면 null: 산술({@code $((}), 주석,
     * {@code case}(그 패턴이 괄호를 닫는다), here-document, 닫는 괄호 없음; 사내 서버가 아니면 backquote 와 다른 치환을 품은 큰따옴표 문자열도.
     */
    static Integer substitutionEnd(String[] cs, int start, int nested) {
        if ("(".equals(at(cs, start))) {
            return null;
        }
        int depth = 1;
        for (int i = start; i < cs.length; i++) {
            String ch = cs[i];
            if (ch.equals("\\")) {
                i++;
                continue;
            }
            if (ch.equals("'")) {
                int end = indexOf(cs, "'", i + 1);
                if (end < 0) {
                    return null;
                }
                i = end;
                continue;
            }
            if (ch.equals("\"")) {
                int j = i + 1;
                for (; j < cs.length && !cs[j].equals("\""); j++) {
                    if (cs[j].equals("\\")) {
                        j++;
                    } else if (substitutes(cs, j)) {
                        Integer end = spanEnd(cs, j, nested + 1);
                        if (end == null) {
                            return null;
                        }
                        j = end;
                    }
                }
                if (j >= cs.length) {
                    return null;
                }
                i = j;
                continue;
            }
            if (ch.equals("`")) {
                Integer end = spanEnd(cs, i, nested + 1);
                if (end == null) {
                    return null;
                }
                i = end;
                continue;
            }
            if (ch.equals("#")) {
                return null;
            }
            if (ch.equals("<") && "<".equals(at(cs, i + 1))) {
                if (!"<".equals(at(cs, i + 2))) {
                    return null;
                }
                i += 2;
                continue;
            }
            if (ch.equals("(")) {
                depth++;
            } else if (ch.equals(")") && --depth == 0) {
                return test(CASE_WORD, join(cs, start, i)) ? null : i;
            }
        }
        return null;
    }

    /** {@code cs[i]} 에서 시작하는 backquote·{@code $((…))}·{@code $(…)} 의 마지막 글자; null 은 {@link #substitutionEnd} 와 같다. */
    private static Integer spanEnd(String[] cs, int i, int nested) {
        if (BOX_LINE.get() == null || nested > MAX_NESTED) {
            return null;
        }
        if (cs[i].equals("`")) {
            // 앞에 역슬래시가 없는 첫 backquote 가, 코드가 어떤 따옴표를 품었든, 그것을 닫는다.
            for (int j = i + 1; j < cs.length; j++) {
                if (cs[j].equals("\\")) {
                    j++;
                } else if (cs[j].equals("`")) {
                    return j;
                }
            }
            return null;
        }
        return "(".equals(at(cs, i + 2)) ? arithmeticEnd(cs, i, nested) : substitutionEnd(cs, i + 2, nested);
    }

    private static final Pattern ARITHMETIC_VALUE = Pattern.compile("^\\$(\\{[A-Za-z_][A-Za-z0-9_]*\\}|[A-Za-z0-9_?#$!])");
    private static final Pattern ARITHMETIC_CHAR = Pattern.compile("[0-9A-Za-z_ \\t\\n+*/%<>=!&|^~?:,-]");
    private static final Pattern VALUED = Pattern.compile("[A-Za-z_$`]");

    /** {@code cs[i]} 의 {@code $((…))} 의 마지막 {@code )}, 수·이름·연산자·치환만 품었을 때; 아니면 null. */
    private static Integer arithmeticEnd(String[] cs, int i, int nested) {
        int depth = 0;
        for (int j = i + 3; j < cs.length; j++) {
            String ch = cs[j];
            if (substitutes(cs, j)) {
                Integer end = spanEnd(cs, j, nested + 1);
                if (end == null) {
                    return null;
                }
                j = end;
            } else if (ch.equals("$")) {
                Matcher m = ARITHMETIC_VALUE.matcher(join(cs, j, j + 200));
                if (!m.find()) {
                    return null;
                }
                j += m.end() - 1;
            } else if (ch.equals("(")) {
                if (cs[j - 1].equals("<") || cs[j - 1].equals(">")) {
                    return null;
                }
                depth++;
            } else if (ch.equals(")")) {
                if (depth == 0) {
                    return ")".equals(at(cs, j + 1)) ? j + 1 : null;
                }
                depth--;
            } else if (!test(ARITHMETIC_CHAR, ch)) {
                return null;
            }
        }
        return null;
    }

    /** {@code cs[i]} 와 {@code cs[end]} 의 backquote 사이의 코드, 셸이 실행하는 대로; 그 안의 따옴표를 셸마다 다르게 읽으면 null. */
    private static String backquoted(String[] cs, int i, int end, boolean quoted) {
        StringBuilder code = new StringBuilder();
        for (int j = i + 1; j < end; j++) {
            String ch = cs[j];
            if (ch.equals("\"") && quoted) {
                return null;
            }
            if (!ch.equals("\\")) {
                code.append(ch);
                continue;
            }
            String next = cs[++j];
            if (next.equals("\"") || next.equals("\n")) {
                return null;
            }
            code.append("$`\\".contains(next) ? next : ch + next);
        }
        return code.toString();
    }

    private static final Pattern QUOTING = Pattern.compile("['\"\\\\]");
    private static final Pattern TEST_BRACKET = Pattern.compile("(^|[ \\t\\n;&|(!])\\[\\[?(?=[ \\t\\n])");
    private static final Pattern PLAIN_SUBSCRIPT = Pattern.compile(
            "\\[[^\\[\\]'\"\\\\{}()`$]*+(?:\\$(?:\\{[A-Za-z0-9_]+\\}|(?!\\{))[^\\[\\]'\"\\\\{}()`$]*+)*+\\]");
    private static final Pattern SUBSCRIPT_CODE = Pattern.compile("\\[.*(\\$\\(|`)", Pattern.DOTALL);
    private static final Pattern NOT_NAME = Pattern.compile("[^A-Za-z0-9_]+");

    /** 줄이, 따옴표 안이든 밖이든, 치환을 품은 배열 첨자를 갖는가: 그것을 값으로 다시 읽는 산술은 그 코드를 실행한다. */
    private static boolean subscriptRuns(String line) {
        String left = TEST_BRACKET.matcher(line).replaceAll("$1");
        // 따옴표를 품지 않은 첨자만 보이는 곳에서 끝난다: bash 는 따옴표나 ${…} 속의 ] 를 지나친다.
        for (String before = ""; !before.equals(left);) {
            before = left;
            left = PLAIN_SUBSCRIPT.matcher(left).replaceAll("");
        }
        return test(SUBSCRIPT_CODE, QUOTING.matcher(left).replaceAll(""));
    }

    /**
     * {@code cs[i]} 부터 {@code cs[end]} 까지의 {@code $((…))} 속 치환들의 코드; 읽지 못하는 것이 있거나, 값이 코드를 품을 수 있거나,
     * 무엇이 실행될지를 고르는 변수의 이름이 있으면(그 값을 바꿀 수 있다) null.
     */
    private static List<String> arithmeticCode(String[] cs, int i, int end) {
        List<String> out = new ArrayList<>();
        boolean valued = false;
        StringBuilder own = new StringBuilder();
        for (int j = i + 3; j < end - 1; j++) {
            valued |= test(VALUED, cs[j]);
            if (!substitutes(cs, j)) {
                own.append(cs[j]);
                continue;
            }
            own.append(' ');
            Integer to = spanEnd(cs, j, 0);
            List<String> code = to == null ? null : codesOf(cs, j, to, true);
            if (code == null) {
                return null;
            }
            out.addAll(code);
            j = to;
        }
        if (NOT_NAME.splitAsStream(own).anyMatch(name -> test(PICKS_PROGRAM, name))) {
            return null;
        }
        return valued && subscriptRuns(BOX_LINE.get()) ? null : out;
    }

    /** {@code cs[i]} 부터 {@code cs[end]} 까지의 backquote·{@code $((…))}·{@code $(…)} 가 실행하는 코드. */
    private static List<String> codesOf(String[] cs, int i, int end, boolean quoted) {
        if (cs[i].equals("`")) {
            String code = backquoted(cs, i, end, quoted);
            return code == null ? null : List.of(code);
        }
        return cs[i + 2].equals("(") ? arithmeticCode(cs, i, end) : List.of(join(cs, i + 2, end));
    }

    private static final Pattern HARD_BRACE = Pattern.compile("`|<\\(|\"[^\"]*\\$\\([^\")]*\"");
    private static final Pattern HEREDOC_OP = Pattern.compile("^[0-9]*<<-?\\z");
    private static final Pattern LEADING_TABS = Pattern.compile("^\\t+");
    private static final Pattern QUOTED_DELIMITER = Pattern.compile("['\"\\\\]");
    private static final Pattern HEREDOC_EXPANDS = Pattern.compile("[$`\\\\]");
    private static final Pattern DIGITS = Pattern.compile("^[0-9]+\\z");

    /**
     * 명령줄을 POSIX 셸처럼, 그것이 실행하는 모든 명령을 찾을 만큼 읽는다: 단어(따옴표 제거, escape·줄 잇기 적용, 확장 표시), 각 명령의 리다이렉션,
     * 그리고 {@code |}·{@code ||}·{@code &&}·{@code ;}·{@code &}·줄바꿈·{@code (}·{@code )}·홀로 선 {@code {}·{@code }} 로 끊은
     * 명령들. 끊을 수 있는 명령 치환의 코드는 따로 두어 한 줄로 판정한다. 읽지 않는 것은 거절한다.
     */
    static ShellRead readShell(String command) {
        return new ShellReader(command).read();
    }

    /** {@link #readShell} 의 상태 — TS 의 closure 들이 함께 쓰는 변수들. */
    private static final class ShellReader {
        private final Refusals r = new Refusals();
        private final String[] cs;
        private final List<SimpleCommand> commands = new ArrayList<>();
        private final List<String> substitutions = new ArrayList<>();
        private SimpleCommand simple = new SimpleCommand();
        private ShellWord cur;
        private boolean braceOpen;
        private Redirect pending;
        /** 이 줄의 here-document 들, 순서대로: 본문은 줄바꿈 뒤에 온다. */
        private List<Redirect> heredocs = new ArrayList<>();
        private boolean background;
        private int i;

        ShellReader(String command) {
            this.cs = codePoints(command);
        }

        private static boolean isHeredoc(Redirect rd) {
            return test(HEREDOC_OP, rd.op);
        }

        private ShellWord word() {
            if (cur == null) {
                cur = new ShellWord();
            }
            return cur;
        }

        private void endCommand() {
            if (pending != null) {
                if (isHeredoc(pending)) {
                    r.refuse("<<", HEREDOC_OPEN_WHY);
                }
                simple.redirects.add(pending);
            }
            pending = null;
            if (!simple.words.isEmpty() || !simple.redirects.isEmpty()) {
                commands.add(simple);
            }
            simple = new SimpleCommand();
        }

        private void endWord() {
            ShellWord w = cur;
            cur = null;
            boolean brace = braceOpen;
            braceOpen = false;
            if (w == null) {
                return;
            }
            // 치환 속 따옴표가 어디서 끝나는지는 bracesExpand 가 따라가지 않는다.
            w.brace = brace && (bracesExpand(w.raw) || (BOX_LINE.get() != null && test(HARD_BRACE, w.raw)));
            if (pending != null) {
                pending.target = w;
                simple.redirects.add(pending);
                if (isHeredoc(pending)) {
                    heredocs.add(pending);
                }
                pending = null;
                return;
            }
            if (w.raw.equals("{") || w.raw.equals("}")) {
                // 명령이 시작하는 자리에서만 셸의 것이다; 다른 자리에서는 인자이고 명령이 그 뒤로 이어진다.
                if (!rawAt(simple.words, 0, "function") && !simple.words.stream().allMatch(b -> BEFORE_GROUP.contains(b.raw))) {
                    r.refuse(w.raw, STRAY_BRACE_WHY);
                }
                endCommand();
                simple.closes = w.raw.equals("}") ? w.raw : null;
                return;
            }
            simple.words.add(w);
        }

        private static void expansion(ShellWord w, boolean quoted, String name) {
            w.dollar = true;
            if (name != null) {
                w.vars.add(name);
            }
            if (!quoted || w.text.isEmpty()) {
                w.open = true;
            }
        }

        /** {@code cs[i]} 부터 {@code cs[end]} 까지의 치환: 그것이 실행하는 코드는 따로 두고, 결과는 확장이다. */
        private void substitution(ShellWord w, int end, List<String> codes) {
            String text = join(cs, i, end + 1);
            if (!heredocs.isEmpty() && text.contains("\n")) {
                r.refuse(text.startsWith("`") ? "`" : text.substring(0, 2), HEREDOC_IN_SUBST_WHY);
            }
            substitutions.addAll(codes);
            w.raw += text;
            w.text += text;
            i = end + 1;
        }

        /** {@code cs[i]} 의 backquote 나 {@code $(} 를 읽는다; 읽지 못하면 false. */
        private boolean substituted(boolean quoted) {
            Integer end = cs[i].equals("$") && !"(".equals(at(cs, i + 2)) ? substitutionEnd(cs, i + 2, 0) : spanEnd(cs, i, 0);
            List<String> codes = end == null ? null : codesOf(cs, i, end, quoted);
            if (codes == null) {
                return false;
            }
            ShellWord w = word();
            expansion(w, quoted, null);
            substitution(w, end, codes);
            return true;
        }

        /** 이 줄의 here-document 본문들, {@code cs[i]} 부터: 각각 끝 표시인 줄까지. 본문은 셸이 펼칠 것이 없을 때만 둔다. */
        private void heredocBodies() {
            for (Redirect h : heredocs) {
                ShellWord d = h.target;
                boolean strip = h.op.endsWith("-");
                StringBuilder body = new StringBuilder();
                boolean closed = false;
                while (i < cs.length) {
                    int e = indexOf(cs, "\n", i);
                    if (e < 0) {
                        e = cs.length;
                    }
                    String[] chars = Arrays.copyOfRange(cs, i, e);
                    i = e + 1;
                    for (String c : chars) {
                        if (!c.equals("\t") && invisible(c)) {
                            r.refuse(invisiblePart(c), INVISIBLE_WHY);
                        }
                    }
                    String joined = String.join("", chars);
                    String line = strip ? LEADING_TABS.matcher(joined).replaceFirst("") : joined;
                    if (line.equals(d.text)) {
                        closed = true;
                        break;
                    }
                    body.append(line).append('\n');
                }
                if (!closed) {
                    r.refuse("<<", HEREDOC_OPEN_WHY);
                }
                // 따옴표가 없으면 셸이 본문을 펼친다 — 펼칠 것이 없는 본문은 쓴 그대로 명령에 간다.
                if (!d.dollar && (test(QUOTED_DELIMITER, d.raw) || !test(HEREDOC_EXPANDS, body.toString()))) {
                    h.body = body.toString();
                }
            }
            heredocs = new ArrayList<>();
        }

        ShellRead read() {
            String quote = null;
            // 열린 작은따옴표가 $' 인가.
            boolean ansi = false;
            // 따옴표 앞의, 따옴표 밖 $ 가 마지막으로 선 자리.
            int dollarAt = -1;
            i = 0;
            while (i < cs.length) {
                String ch = cs[i];
                String next = at(cs, i + 1);
                if (!ch.equals("\t") && !ch.equals("\n") && invisible(ch)) {
                    r.refuse(invisiblePart(ch), INVISIBLE_WHY);
                    i++;
                    continue;
                }
                if ("'".equals(quote)) {
                    ShellWord w = word();
                    if (ansi && ch.equals("\\") && ("'".equals(next) || "\\".equals(next))) {
                        if (next.equals("'")) {
                            r.refuse("$'", ANSI_QUOTE_WHY);
                        }
                        w.raw += ch + next;
                        w.text += ch + next;
                        i += 2;
                        continue;
                    }
                    w.raw += ch;
                    if (ch.equals("'")) {
                        quote = null;
                    } else {
                        w.text += ch;
                    }
                    i++;
                    continue;
                }
                if ("\"".equals(quote)) {
                    ShellWord w = word();
                    if (ch.equals("\"")) {
                        w.raw += ch;
                        quote = null;
                        i++;
                        continue;
                    }
                    if (ch.equals("\\") && next != null && "$`\"\\\n".contains(next)) {
                        w.raw += ch + next;
                        if (!next.equals("\n")) {
                            w.text += next;
                        }
                        i += 2;
                        continue;
                    }
                    boolean substitutes = substitutes(cs, i);
                    if (substitutes && substituted(true)) {
                        continue;
                    }
                    if (substitutes) {
                        r.refuse(ch.equals("`") ? "`" : "$(", SUBST_WHY);
                    } else if (ch.equals("$") && "[".equals(next)) {
                        r.refuse("$[", OLD_ARITHMETIC_WHY);
                    } else if (ch.equals("$") && (isParamStart(next) || "{".equals(next))) {
                        expansion(w, true, expandedName(cs, i));
                    }
                    w.raw += ch;
                    w.text += ch;
                    i++;
                    continue;
                }
                if (ch.equals(" ") || ch.equals("\t")) {
                    endWord();
                    i++;
                    continue;
                }
                if (ch.equals("\n")) {
                    endWord();
                    endCommand();
                    i++;
                    heredocBodies();
                    continue;
                }
                if (ch.equals("#") && cur == null) {
                    while (i < cs.length && !cs[i].equals("\n")) {
                        i++;
                    }
                    continue;
                }
                if (ch.equals("\\")) {
                    if (next == null) {
                        r.refuse("\\", TRAILING_BACKSLASH_WHY);
                        i++;
                        continue;
                    }
                    if (!next.equals("\n")) {
                        ShellWord w = word();
                        w.raw += ch + next;
                        w.text += next;
                    }
                    i += 2;
                    continue;
                }
                if (ch.equals("'") || ch.equals("\"")) {
                    quote = ch;
                    ansi = ch.equals("'") && dollarAt >= 0 && dollarAt == i - 1;
                    word().raw += ch;
                    i++;
                    continue;
                }
                if (substitutes(cs, i)) {
                    if (substituted(false)) {
                        continue;
                    }
                    r.refuse(ch.equals("`") ? "`" : "$(", SUBST_WHY);
                    i++;
                    continue;
                }
                if (ch.equals("$") && "{".equals(next)) {
                    ShellWord w = word();
                    expansion(w, false, expandedName(cs, i));
                    int j = i;
                    StringBuilder text = new StringBuilder();
                    while (j < cs.length && !cs[j].equals("}")) {
                        text.append(cs[j++]);
                    }
                    if (j >= cs.length) {
                        r.refuse("${", UNCLOSED_WHY);
                        i = j;
                        continue;
                    }
                    text.append('}');
                    String t = text.toString();
                    if (t.contains("$(") || t.contains("`")) {
                        r.refuse("$(", SUBST_WHY);
                    }
                    if (BOX_LINE.get() != null && (t.contains("<(") || t.contains(">("))) {
                        r.refuse("<(", PROC_SUBST_WHY);
                    }
                    w.raw += t;
                    w.text += t;
                    i = j + 1;
                    continue;
                }
                if (ch.equals("$") && "[".equals(next)) {
                    r.refuse("$[", OLD_ARITHMETIC_WHY);
                }
                if (ch.equals("$") && (isParamStart(next) || "'".equals(next) || "\"".equals(next))) {
                    dollarAt = i;
                    expansion(word(), false, expandedName(cs, i));
                }
                if (ch.equals("|")) {
                    endWord();
                    SimpleCommand feeds = simple;
                    endCommand();
                    if (!"|".equals(next) && !feeds.words.isEmpty()) {
                        simple.fedBy = feeds;
                    }
                    i += "|".equals(next) || "&".equals(next) ? 2 : 1;
                    continue;
                }
                if (ch.equals(";")) {
                    endWord();
                    endCommand();
                    i += ";".equals(next) ? 2 : 1;
                    continue;
                }
                if (ch.equals("&")) {
                    endWord();
                    if (">".equals(next)) {
                        String op = ">".equals(at(cs, i + 2)) ? "&>>" : "&>";
                        pending = new Redirect(op);
                        i += op.length();
                        continue;
                    }
                    endCommand();
                    if (!"&".equals(next)) {
                        background = true;
                    }
                    i += "&".equals(next) ? 2 : 1;
                    continue;
                }
                if (ch.equals("(") || ch.equals(")")) {
                    endWord();
                    endCommand();
                    simple.closes = ch.equals(")") ? ch : null;
                    i++;
                    continue;
                }
                if (ch.equals("<") || ch.equals(">")) {
                    // 연산자 바로 앞에 쓴 descriptor 는 단어가 아니라 그 리다이렉션의 것이다.
                    String fd = "";
                    boolean joined = cur != null;
                    if (cur != null && test(DIGITS, cur.raw)) {
                        fd = cur.raw;
                        cur = null;
                    } else {
                        endWord();
                    }
                    if ("(".equals(next)) {
                        Integer end = BOX_LINE.get() == null || ch.equals(">") || joined || (pending != null && isHeredoc(pending)) ? null
                                : substitutionEnd(cs, i + 2, 0);
                        if (end != null) {
                            // 파이프의 이름({@code /dev/fd/63}): 한 단어이고, 옵션이 되지 않는다.
                            ShellWord w = word();
                            w.dollar = true;
                            substitution(w, end, List.of(join(cs, i + 2, end)));
                            continue;
                        }
                        r.refuse(ch + "(", PROC_SUBST_WHY);
                        i += 2;
                        continue;
                    }
                    String op = ch;
                    int j = i + 1;
                    if (ch.equals("<")) {
                        if ("<".equals(at(cs, j)) && "<".equals(at(cs, j + 1))) {
                            op = "<<<";
                            j += 2;
                        } else if ("<".equals(at(cs, j))) {
                            op = "-".equals(at(cs, j + 1)) ? "<<-" : "<<";
                            j += op.length() - 1;
                        } else if (">".equals(at(cs, j)) || "&".equals(at(cs, j))) {
                            op += cs[j++];
                        }
                    } else if (">".equals(at(cs, j)) || "|".equals(at(cs, j)) || "&".equals(at(cs, j))) {
                        op += cs[j++];
                    }
                    pending = new Redirect(fd + op);
                    i = j;
                    continue;
                }
                ShellWord w = word();
                if (ch.equals("*") || ch.equals("?") || ch.equals("[") || ch.equals("]")) {
                    w.glob = true;
                }
                if (ch.equals("{")) {
                    braceOpen = true;
                }
                w.raw += ch;
                w.text += ch;
                i++;
            }
            if (quote != null) {
                r.refuse(quote, UNCLOSED_WHY);
            }
            endWord();
            endCommand();
            if (!heredocs.isEmpty()) {
                r.refuse("<<", HEREDOC_OPEN_WHY);
            }
            if (!r.reasons.isEmpty()) {
                return new ShellRead(null, null, false, r.reasons);
            }
            return new ShellRead(commands, substitutions, background, null);
        }
    }

    // /tmp 바로 아래에서만: 거기서는 커널이 다른 계정이 심은 링크를 따라가지 않는다 — 그 아래 디렉토리에는 그런 보호가 없다.
    private static final Pattern TMP_FILE = Pattern.compile("^/tmp/(?!\\.\\.?\\z)[^/]+\\z");

    /** 아무것도 남기지 않는 쓰기의 대상: 버리거나, {@code /tmp} 바로 아래에 이름을 그대로 쓴 파일. */
    static boolean discardedOrTmp(ShellWord w) {
        return w != null && !w.dollar && !w.open && !w.glob && !w.brace
                && (List.of("/dev/null", "/dev/stdout", "/dev/stderr").contains(w.text) || test(TMP_FILE, w.text));
    }

    /** {@code tmp} 라는 이름의 경로 조각, 또는 흔히 그런 경로를 담는 변수 — 거기에는 묻지 않고 쓴 파일이 있을 수 있다. */
    private static final Pattern TMP_PATH = Pattern.compile("(^|[/=@:,'\"(\\[])tmp(\\z|[/,:'\")\\]])");
    private static final Pattern TMP_VAR = Pattern.compile("\\$\\{?(TMPDIR|TMP|TEMP|TEMPDIR)" + NOT_WORD_AFTER);
    private static final Pattern WS_RUN = Pattern.compile(WS + "+");

    static boolean namesTmpPath(String text) {
        for (String t : WS_RUN.split(text, -1)) {
            if (test(TMP_PATH, t)) {
                return true;
            }
        }
        return false;
    }

    static boolean mentionsTmp(ShellWord w) {
        return w != null && (namesTmpPath(w.text) || test(TMP_VAR, w.raw));
    }

    private static final String TMP_WHY = "명령줄이 /tmp 를 가리키거나 /tmp 에서 실행돼요 — /tmp 에는 묻지 않고 쓴 파일이 있을 수 있어, "
            + "목록 밖의 명령은 그 파일을 실행하거나 읽어 동작할 수 있어 물어봐요.";

    private static final Pattern LEADING_DIGITS = Pattern.compile("^[0-9]+");
    private static final Pattern DUP_TARGET = Pattern.compile("^([0-9]+|-)\\z");

    // 상대 경로와 홈 아래는 작업하는 곳으로 센다 — 줄 안의 cd 는 따라가지 않는다.
    private static AskKind redirectKind(ShellWord target) {
        if (target == null || !literal(target) || target.text.isEmpty() || target.text.contains("..")) {
            return AskKind.REDIRECT;
        }
        if (target.text.startsWith("/tmp/")) {
            return AskKind.REDIRECT_TMP;
        }
        return target.text.startsWith("/") || (target.text.startsWith("~") && !target.text.startsWith("~/")) ? AskKind.REDIRECT : AskKind.REDIRECT_WORK;
    }

    private static final Set<String> DELETES = Set.of("rm", "rmdir", "unlink", "shred", "truncate");

    private static AskKind alwaysKind(AlwaysAsked always, String name, List<ShellWord> args) {
        if (!DELETES.contains(name)) {
            return always.kind();
        }
        List<ShellWord> targets = args.stream().filter(a -> !a.text.startsWith("-")).toList();
        boolean inTmp = !targets.isEmpty() && targets.stream()
                .allMatch(a -> !a.dollar && !a.open && !a.brace && a.text.startsWith("/tmp/") && a.text.length() > 5 && !a.text.contains(".."));
        return inTmp ? AskKind.DELETE_TMP : AskKind.DELETE;
    }

    // ---------------------------------------------------------------- 시작 디렉토리 안에 명령이 쓰는 파일

    /**
     * 지금 판정하는 줄이 묻지 않고 쓸 수 있는 자리. null 이면 모든 쓰기를 묻는다 — 시작 디렉토리를 모르거나 줄이 {@code HOME}·{@code CDPATH} 를 바꾼다.
     * {@code dirs}: 줄의 명령이 돌 수 있는 모든 디렉토리, 다 알지 못하면 null. {@code fetches}: 줄이 curl 로 밖에서 받는다. {@code runs}: 줄이
     * 셸에 실행시키거나 경로로 실행하는 파일의 이름. {@code given}: 줄이 그것을
     * 실행할 수 있는 다른 프로그램에 파일을 주는 단어들, 셸이 정하는 것은 빈 글자. {@code stdin}: 지금 판정하는 명령이 받는, 본문을 읽은 here-document.
     */
    record Place(String start, List<String> dirs, boolean fetches, Set<String> runs, List<String> given, String stdin) {

        Place in(List<String> otherDirs) {
            return new Place(start, otherDirs, fetches, runs, given, stdin);
        }

        Place reading(String body) {
            return new Place(start, dirs, fetches, runs, given, body);
        }
    }

    // judgeCommand 와 줄 안의 줄마다 제 판정 동안만 세운다 — TRUSTED_ORGS 와 같다.
    private static final ThreadLocal<Place> PLACE = new ThreadLocal<>();

    private static <T> T placed(Place p, Supplier<T> run) {
        Place outer = PLACE.get();
        PLACE.set(p);
        try {
            return run.get();
        } finally {
            if (outer == null) {
                PLACE.remove();
            } else {
                PLACE.set(outer);
            }
        }
    }

    private static final Pattern CONTROL_CHAR = Pattern.compile("\\p{Cc}");
    private static final Pattern ROOTED = Pattern.compile("^[/~]");
    private static final Pattern LAST_SLASHES = Pattern.compile("/+\\z");

    /** 셸이 정하는 것이 없는 단어가 이름하는 경로; 홈의 것이 아닌 {@code ~} 까지, 아니면 null. */
    private static String literalPath(ShellWord w) {
        if (w == null || !literal(w) || w.text.isEmpty() || test(CONTROL_CHAR, w.text)) {
            return null;
        }
        return w.text.startsWith("~") && !w.raw.equals("~") && !w.raw.startsWith("~/") ? null : w.text;
    }

    private static String fileName(String path) {
        String p = LAST_SLASHES.matcher(path).replaceFirst("");
        return p.substring(p.lastIndexOf('/') + 1);
    }

    /** 경로일 수 있는 모든 자리: 그 자신, 또는 줄이 있을 수 있는 디렉토리마다 그 아래. 알지 못하면 null. */
    private static List<String> placesOf(String path) {
        if (test(ROOTED, path)) {
            return List.of(path);
        }
        Place place = PLACE.get();
        return place == null || place.dirs() == null ? null : place.dirs().stream().map(d -> d + "/" + path).toList();
    }

    /** 어느 계정이나 쓰는 디렉토리: 남이 심은 링크를 거기서는 따라간다. */
    private static final Pattern SHARED_DIR = Pattern.compile("^/(var/)?tmp(/|\\z)");
    private static final Pattern EMPTY_STEPS = Pattern.compile("/(\\.?/)+");

    private static String plainPath(String path) {
        return EMPTY_STEPS.matcher(path).replaceAll("/");
    }

    private static boolean insideOf(String path, String dir, String start) {
        return writtenInside(path, dir) && (dir.equals(start) || !test(SHARED_DIR, plainPath(path)));
    }

    /**
     * 경로일 수 있는 자리들, 모두 시작 디렉토리나 — 상대 경로면 — 줄의 {@code cd} 가 이름한 디렉토리 안일 때. 어느 하나라도 아니거나 알지 못하면 null.
     * {@code log}: {@code cd} 로 닿은 {@code /tmp} 바로 아래 파일은, 온 이름으로 적었을 때처럼, 뺀다.
     */
    private static List<String> judgedPlaces(String path, boolean log) {
        Place place = PLACE.get();
        if (place == null) {
            return null;
        }
        String start = place.start();
        if (test(ROOTED, path)) {
            return insideOf(path, start, start) ? List.of(path) : null;
        }
        if (place.dirs() == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String d : place.dirs()) {
            String p = d + "/" + path;
            if (insideOf(p, start, start) || insideOf(p, d, start)) {
                out.add(p);
            } else if (!log || !test(TMP_FILE, plainPath(p))) {
                return null;
            }
        }
        return out;
    }

    private static final Pattern DATA_NAME = Pattern.compile("\\.(json|jsonl|ndjson|csv|tsv|txt|log|out|err|md|html|xml)\\z", Pattern.CASE_INSENSITIVE);
    private static final String UNREAD_SCRIPT_WHY = "셸 스크립트로 쓰이는 파일인데, 무엇이 적힐지 규칙이 미리 읽지 못해요 — 내용을 읽을 수 있게 scp 나 따옴표 친 여러 줄 입력(<<)으로 쓰면 내용으로 판정해요.";
    private static final String FETCHED_RUN_WHY = "밖에서 받은 파일을 같은 줄의 다른 프로그램에 줘요 — 받은 코드가 바로 실행될 수 있어 물어봐요.";
    private static final String FETCHED_WHY = "밖에서 받은 것을 데이터가 아닐 수 있는 이름의 파일로 써요 — 받은 코드는 묻지 않고 실행될 수 있어 물어봐요.";

    /**
     * 명령이 쓰는 파일을 묻는 이유 — 올리기를 묻는 것({@link #judgePath})과 같다. 시작 디렉토리나 줄이 들어가는 디렉토리 안인지 모르면 null. {@code content}: 쓰는 내용,
     * 규칙이 읽지 못하면 null — 그때는 셸 스크립트를 묻고, 줄이 밖에서 받은 것을 데이터의 이름이 아닌 파일에 쓰거나 프로그램에 주는 것도 묻는다. {@code kept}: 박스에
     * 있던 파일이 이름만 바뀐 것. {@code log}: {@link #judgedPlaces}.
     */
    private static List<VerdictReason> fileReasons(ShellWord w, String content, boolean kept, boolean log) {
        Place place = PLACE.get();
        String path = literalPath(w);
        List<String> at = path == null ? null : judgedPlaces(path, log);
        if (at == null) {
            return null;
        }
        if (at.isEmpty()) {
            return List.of();
        }
        for (String p : at) {
            VerdictReason weighty = weightyFile(plainPath(p));
            if (weighty != null) {
                return List.of(base(w.raw, weighty.why()).orKind(weighty.kind()));
            }
        }
        boolean run = place.runs().contains(fileName(path));
        if (content != null) {
            return scriptReasons(path, content.getBytes(StandardCharsets.UTF_8), run);
        }
        if (!kept && (run || test(SCRIPT_NAME, path))) {
            return List.of(base(w.raw, UNREAD_SCRIPT_WHY));
        }
        if (!kept && place.fetches() && place.given().stream().anyMatch(g -> g.isEmpty() || g.contains(fileName(path)))) {
            return List.of(base(w.raw, FETCHED_RUN_WHY));
        }
        return !kept && place.fetches() && !test(DATA_NAME, path) ? List.of(base(w.raw, FETCHED_WHY)) : List.of();
    }

    /** 실제로 실행되는 명령의 단어들: 복합 명령의 예약어, 할당, wrapper 뒤. */
    private static List<ShellWord> ranWords(List<ShellWord> words) {
        List<ShellWord> ws = words;
        for (int depth = 0; depth <= MAX_DEPTH; depth++) {
            ws = withoutReservedLeading(ws);
            while (!ws.isEmpty() && test(ASSIGNMENT, ws.get(0).raw)) {
                ws = ws.subList(1, ws.size());
            }
            Wrapper wrapper = ws.isEmpty() ? null : WRAPPERS.get(fileName(ws.get(0).text));
            if (wrapper == null) {
                return ws;
            }
            if (!(wrapper.run(ws.subList(1, ws.size())) instanceof Integer at)) {
                return List.of();
            }
            ws = ws.subList(Math.min(1 + at, ws.size()), ws.size());
        }
        return List.of();
    }

    private static final Pattern CD_OPTION = Pattern.compile("^-[LPe@]+\\z");
    private static final Pattern SIGNED = Pattern.compile("^[-+]");

    /**
     * 줄이 있을 수 있는 모든 디렉토리, {@code from} 까지: {@code cd} 가 되었는지, 서브셸 안인지, 다시 도는지는 따라가지 않으므로 더하기만 한다.
     * 규칙이 모르는 곳으로 가면 null.
     */
    private static List<String> lineDirs(List<SimpleCommand> commands, List<String> from) {
        Set<String> dirs = new LinkedHashSet<>(from);
        for (SimpleCommand c : commands) {
            List<ShellWord> ws = ranWords(c.words);
            if (ws.isEmpty()) {
                continue;
            }
            String name = ws.get(0).text;
            if ((name.equals("trap") || name.equals("alias")) && ws.size() > 1) {
                return null;
            }
            if (!CHDIRS.contains(name)) {
                continue;
            }
            List<ShellWord> to = ws.subList(1, ws.size()).stream().filter(a -> !test(CD_OPTION, a.raw) && !a.raw.equals("--")).toList();
            if (!name.equals("cd") && to.isEmpty()) {
                continue;
            }
            String path = to.isEmpty() ? "~" : literalPath(to.get(0));
            if (to.size() > 1 || path == null || test(SIGNED, path) || Arrays.asList(path.split("/")).contains("..")) {
                return null;
            }
            dirs.addAll(test(ROOTED, path) ? List.of(path) : List.copyOf(dirs).stream().map(d -> d + "/" + path).toList());
            if (dirs.size() > 32) {
                return null;
            }
        }
        return List.copyOf(dirs);
    }

    /** {@code HOME} 이나 {@code CDPATH} 를 값을 읽는 것이 아니게 이름한다: 그때 {@code ~} 와 {@code cd} 는 다른 곳일 수 있다. */
    private static final Pattern MOVES_HOME = Pattern.compile("(^|[^$A-Za-z0-9_{])(HOME|CDPATH)(?![A-Za-z0-9_])|\\{(HOME|CDPATH):?=");
    private static final Pattern NAMES_CURL = Pattern.compile("(^|[" + WS_CHARS + "/;|&(])curl(" + WS + "|\\z)");

    /** curl 의 단어들이 이 박스만 이름하는가. */
    private static boolean fromItself(List<ShellWord> args) {
        Scan s = scan(args, CURL_VALUE, CURL_LONG_VALUE);
        return !s.pos.isEmpty() && s.pos.stream().allMatch(u -> test(LOCAL_URL, u.text))
                && Stream.of("--url", "-x", "--proxy", "--resolve", "-K", "--config").noneMatch(s.values::containsKey);
    }

    private static boolean fetches(ShellRead read) {
        if (!read.ok()) {
            return false;
        }
        return read.commands().stream().anyMatch(c -> {
            List<ShellWord> ws = ranWords(c.words);
            String name = fileName(ws.isEmpty() ? "" : ws.get(0).text);
            return !READ_ONLY_COMMANDS.containsKey(name) && !name.equals("printf") && c.words.stream().anyMatch(w -> test(NAMES_CURL, w.text))
                    && !(name.equals("curl") && fromItself(ws.subList(1, ws.size())));
        }) || read.substitutions().stream().anyMatch(code -> fetches(readShell(code)));
    }

    /** 받은 파일을 실행하지 않거나, 실행하면 묻는 명령; {@link #READ_ONLY_COMMANDS} 와 {@link #RUNS_NO_FILE} 도 그렇다. */
    private static final Set<String> GIVEN_NO_CODE = Set.of("echo", "printf", "curl", "tee", "cp", "mv", "cd", "pushd", "popd", "[", "[[",
            "for", "case", "select", "function", "fi", "done", "esac", "{", "}");
    private static final Pattern STDIN_PATH = Pattern.compile("^(/dev/stdin|/(dev|proc/self)/fd/0)\\z");

    /** 마지막 것이 값을 받는 python 의 짧은 옵션들의 단어. 값은 그 단어 안이나 다음 단어다: {@code -m}, {@code -um}, {@code -uW}, {@code -Xdev}. */
    private static final Pattern PYTHON_VALUED = Pattern.compile("^-[^-cmWX]*([mWX])([\\s\\S]*)\\z");

    /**
     * 인터프리터가 실행할 코드를 이름할 수 있는 단어들: 옵션과 스크립트이고, 스크립트가 받는 것은 아니다. 어느 단어가 스크립트인지 규칙이 모르면
     * 모두.
     */
    private static List<ShellWord> codeWords(Interpreter spec, List<ShellWord> args) {
        for (int i = 0; i < args.size(); i++) {
            String w = args.get(i).text;
            if (w.equals("--")) {
                return args.subList(0, Math.min(i + 2, args.size()));
            }
            Matcher valued = PYTHON_VALUED.matcher(w);
            if (spec == PYTHON && valued.find()) {
                boolean next = valued.group(2).isEmpty();
                if (valued.group(1).equals("m")) {
                    ShellWord word = next ? get(args, i + 1) : null;
                    String module = next ? (word == null ? "" : word.text) : valued.group(2);
                    return module.equals("json.tool") ? args.subList(0, i) : args;
                }
                if (next) {
                    i++;
                }
                continue;
            }
            if (!test(SIGNED_OPTION, w)) {
                return args.subList(0, i + 1);
            }
            if (spec.valued().contains(w)) {
                i++;
            } else if (w.startsWith("--") ? !w.contains("=") : spec != PYTHON) {
                // 다음 단어를 받는지 모르는 옵션은 받을 수도 있다.
                return args;
            }
        }
        return args;
    }

    /** 줄이 실행하는 것을 그 안의 줄까지 더한다: 셸이나 경로가 실행하는 것은 {@code runs}, 다른 프로그램이 실행할 수 있는 것은 {@code given}. */
    private static void addRun(ShellRead read, Set<String> runs, List<String> given, int depth) {
        if (!read.ok() || depth > MAX_DEPTH) {
            return;
        }
        read.substitutions().forEach(code -> addRun(readShell(code), runs, given, depth + 1));
        for (SimpleCommand c : read.commands()) {
            if (heredocShell(c) != null) {
                c.redirects.stream().filter(rd -> rd.body != null).forEach(rd -> addRun(readShell(rd.body), runs, given, depth + 1));
            }
            List<ShellWord> ws = ranWords(c.words);
            if (ws.isEmpty()) {
                continue;
            }
            List<ShellWord> args = ws.subList(1, ws.size());
            String name = fileName(ws.get(0).text);
            if (ws.get(0).text.contains("/")) {
                runs.add(name);
            }
            Interpreter spec = interpreterOf(name);
            if (spec == SHELL_INTERP) {
                args.forEach(a -> runs.add(fileName(a.text)));
                Integer at = shellCodeAt(args);
                if (at != null && at < args.size()) {
                    addRun(readShell(args.get(at).text), runs, given, depth + 1);
                }
                continue;
            }
            if (READ_ONLY_COMMANDS.containsKey(name) || RUNS_NO_FILE.contains(name) || GIVEN_NO_CODE.contains(name)) {
                continue;
            }
            List<ShellWord> words = spec != null && !name.equals("deno") ? codeWords(spec, args)
                    : Stream.concat(args.stream(), c.redirects.stream().filter(rd -> test(READ_REDIRECT, rd.op) && rd.target != null).map(rd -> rd.target)).toList();
            for (ShellWord w : words) {
                given.add(w.dollar || w.open || w.glob || w.brace || w.text.equals("-") || test(STDIN_PATH, w.text) ? "" : w.text);
            }
        }
    }

    /** 그것을 실행하는 것의 자리 안에서 한 줄의 자리. */
    private static Place linePlace(Place outer, ShellRead read) {
        if (outer == null || read.commands().stream().anyMatch(c -> c.words.stream().anyMatch(w -> test(MOVES_HOME, w.text)))) {
            return null;
        }
        Set<String> runs = new HashSet<>(outer.runs());
        List<String> given = new ArrayList<>(outer.given());
        addRun(read, runs, given, 0);
        return new Place(outer.start(), outer.dirs() == null ? null : lineDirs(read.commands(), outer.dirs()), outer.fetches() || fetches(read), runs, given, null);
    }

    /** 명령이 입력 리다이렉션 중 마지막으로 읽는 here-document, 그 본문을 읽었으면. */
    private static String readStdin(SimpleCommand c) {
        Redirect lastIn = last(c.redirects.stream().filter(rd -> test(STDIN_REDIRECT, rd.op)).toList());
        return lastIn != null && test(STDIN_HEREDOC, lastIn.op) ? lastIn.body : null;
    }

    private static final Pattern ECHO_OPTION = Pattern.compile("^-[neE]+\\z");

    /** 명령이 표준 출력에 내는 것, 단어들이 그것을 말할 때; 아니면 null. */
    private static String printed(SimpleCommand c) {
        if (c.words.isEmpty()) {
            return null;
        }
        String first = c.words.get(0).raw;
        List<ShellWord> args = c.words.subList(1, c.words.size());
        if (first.equals("cat") && args.stream().allMatch(a -> a.raw.equals("-"))) {
            return readStdin(c);
        }
        if (first.equals(":") || first.equals("true")) {
            return "";
        }
        boolean echo = first.equals("echo");
        if ((!echo && !first.equals("printf")) || !args.stream().allMatch(CommandRules::literal)) {
            return null;
        }
        List<String> words = args.stream().map(a -> a.text).toList();
        while (echo && !words.isEmpty() && test(ECHO_OPTION, words.get(0))) {
            words = words.subList(1, words.size());
        }
        return String.join(echo ? " " : "\n", words).replace("\\n", "\n").replace("\\t", "\t");
    }

    private static final Pattern TEE_OPTION = Pattern.compile("^(-[aip]+|--append|--ignore-interrupts)\\z");

    /** tee 의 파일들: 그 단어들만으로 어디인지 모르면 null. */
    private static List<VerdictReason> teeReasons(List<ShellWord> args) {
        List<VerdictReason> out = new ArrayList<>();
        boolean ended = false;
        for (ShellWord a : args) {
            if (!ended && a.raw.equals("--")) {
                ended = true;
            } else if (!ended && a.text.startsWith("-")) {
                if (!test(TEE_OPTION, a.raw)) {
                    return null;
                }
            } else if (!discardedOrTmp(a)) {
                List<VerdictReason> r = fileReasons(a, PLACE.get().stdin(), false, true);
                if (r == null) {
                    return null;
                }
                out.addAll(r);
            }
        }
        return out;
    }

    private static final Pattern MV_OPTION = Pattern.compile("^(-[fvnui]+|--force|--verbose|--no-clobber|--update|--interactive)\\z");
    private static final Pattern CP_OPTION = Pattern.compile("^(-[fpvnui]+|--force|--preserve|--verbose|--no-clobber|--update|--interactive)\\z");
    private static final Pattern DIR_ONLY = Pattern.compile("(^|/)\\.?\\z");
    private static final Pattern SLASHES_AFTER = Pattern.compile("(?<=[^\n\r\u2028\u2029])/+\\z");

    /**
     * 파일의 cp 와 mv, 있던 파일 위에도: 방식만 말하는 것이 아닌 옵션이 있거나, 쓴 그대로가 아닌 이름이거나, 밖이면 null. mv 가 가져가는 것도 안이어야
     * 하고, cp 는 비밀값을 가져가지 않는다.
     */
    private static List<VerdictReason> copyReasons(boolean move, List<ShellWord> args) {
        Place place = PLACE.get();
        List<ShellWord> files = new ArrayList<>();
        boolean ended = false;
        for (ShellWord a : args) {
            if (!ended && a.raw.equals("--")) {
                ended = true;
            } else if (!ended && a.text.startsWith("-")) {
                if (!test(move ? MV_OPTION : CP_OPTION, a.raw)) {
                    return null;
                }
            } else {
                files.add(a);
            }
        }
        ShellWord to = files.isEmpty() ? null : files.remove(files.size() - 1);
        String dest = literalPath(to);
        if (dest == null || files.isEmpty()) {
            return null;
        }
        // 시작 디렉토리 자신이나 디렉토리일 수밖에 없는 이름은 쓰는 파일이 아니다.
        boolean asFile = files.size() == 1 && !test(DIR_ONLY, dest)
                && !or(placesOf(dest), List.<String>of()).stream().allMatch(p -> partsOf(p).equals(partsOf(place.start())));
        List<VerdictReason> out = new ArrayList<>();
        for (ShellWord f : files) {
            String from = literalPath(f);
            String name = from == null ? "" : fileName(from);
            if (List.of("", ".", "..", "~").contains(name)) {
                return null;
            }
            boolean script = test(SCRIPT_NAME, name);
            if (move) {
                List<String> at = judgedPlaces(SLASHES_AFTER.matcher(from).replaceFirst(""), false);
                if (at == null) {
                    return null;
                }
                at.stream().map(p -> weightyFile(plainPath(p))).filter(Objects::nonNull).findFirst()
                        .ifPresent(r -> out.add(base(f.raw, r.why()).orKind(r.kind())));
            } else if (Arrays.stream(from.split("/")).anyMatch(n -> SECRET_NAME.matcher(n).matches())) {
                return null;
            }
            List<VerdictReason> file = asFile ? fileReasons(to, null, script, false) : List.of();
            List<VerdictReason> under = fileReasons(to.withText(SLASHES_AFTER.matcher(dest).replaceFirst("") + "/" + name), null, true, false);
            if (file == null || under == null) {
                return null;
            }
            out.addAll(file);
            out.addAll(under);
        }
        return oncePerPart(out);
    }

    private static final Pattern SED_IN_PLACE = Pattern.compile("^-([nErsuz]*)i([A-Za-z0-9._~-]*)\\z");
    private static final Pattern SED_IN_PLACE_LONG = Pattern.compile("^--in-place(=[A-Za-z0-9._~-]*)?\\z");
    private static final Pattern SED_PLAIN_OPTION = Pattern.compile("^-[nErsuz]+\\z");

    /** {@code sed -i} 가 고쳐 쓰는 파일들; 제자리 고치기가 아니거나 단어들만으로 무엇을 하는지 모르면 null. */
    private static List<VerdictReason> sedInPlaceReasons(List<ShellWord> args) {
        if (!args.stream().allMatch(CommandRules::literal)) {
            return null;
        }
        List<ShellWord> rest = new ArrayList<>();
        boolean inPlace = false;
        boolean script = false;
        for (int i = 0; i < args.size(); i++) {
            ShellWord a = args.get(i);
            Matcher m = SED_IN_PLACE.matcher(a.text);
            boolean cluster = m.find();
            if (cluster || test(SED_IN_PLACE_LONG, a.text)) {
                if (test(SCRIPT_NAME, a.text)) {
                    return null;
                }
                inPlace = true;
                if (cluster && !m.group(1).isEmpty()) {
                    ShellWord w = a.withText("-" + m.group(1));
                    w.raw = w.text;
                    rest.add(w);
                }
            } else if (a.text.equals("-e") || a.text.equals("--expression")) {
                script = true;
                rest.addAll(args.subList(i, Math.min(i + 2, args.size())));
                i++;
            } else if (a.text.startsWith("-") && !test(SED_PLAIN_OPTION, a.text)) {
                return null;
            } else {
                rest.add(a);
            }
        }
        if (!inPlace || !SED.check().check(rest).isEmpty()) {
            return null;
        }
        List<ShellWord> pos = scan(rest, "e", List.of("expression")).pos;
        List<ShellWord> files = script || pos.isEmpty() ? pos : pos.subList(1, pos.size());
        if (files.isEmpty()) {
            return null;
        }
        List<VerdictReason> out = new ArrayList<>();
        for (ShellWord f : files) {
            List<VerdictReason> r = fileReasons(f, null, false, false);
            if (r == null) {
                return null;
            }
            out.addAll(r);
        }
        return out;
    }

    private static final Pattern STDOUT_REDIRECT = Pattern.compile("^1?[>&]");

    /** 사내 박스 명령의 리다이렉션이 쓰는 것: 복제·입력·{@code /dev/null}·{@code /tmp} 바로 아래 파일이면 없다. */
    static List<VerdictReason> redirectReasons(SimpleCommand c) {
        List<VerdictReason> out = new ArrayList<>();
        for (Redirect rd : c.redirects) {
            String op = LEADING_DIGITS.matcher(rd.op).replaceFirst("");
            ShellWord t = rd.target;
            if (op.equals("<") || op.equals("<<<") || op.equals("<<") || op.equals("<<-")) {
                continue;
            }
            if ((op.equals(">&") || op.equals("<&")) && t != null && !t.dollar && test(DUP_TARGET, t.text)) {
                continue;
            }
            if (discardedOrTmp(t)) {
                continue;
            }
            // 읽으려고도 연 것({@code <>})은 어디든 묻는다.
            List<VerdictReason> r = op.equals("<>") ? null : fileReasons(t, test(STDOUT_REDIRECT, rd.op) ? printed(c) : null, false, true);
            out.addAll(kinded(redirectKind(t), r != null ? r : List.of(base(rd.op, WRITE_REDIRECT_WHY))));
        }
        return out;
    }

    /**
     * getopt 가 읽은 대로의 옵션과 positional. {@code value}: {@code -x}/{@code --name}(적은 것이 값 받는 이름의 앞부분이면 온 이름) → 그 값,
     * {@code values}: 여러 번 준 옵션의 모든 값, {@code where}: 옵션을 세운 단어(이유의 part).
     */
    static final class Scan {
        final Set<String> shortSet = new LinkedHashSet<>();
        final List<String> longs = new ArrayList<>();
        final Map<String, ShellWord> value = new HashMap<>();
        final Map<String, List<ShellWord>> values = new HashMap<>();
        final Map<String, String> where = new HashMap<>();
        final List<ShellWord> pos = new ArrayList<>();

        void set(String key, ShellWord v) {
            value.put(key, v);
            values.computeIfAbsent(key, k -> new ArrayList<>()).add(v);
        }
    }

    static Scan scan(List<ShellWord> args, String value, List<String> longValue) {
        Scan s = new Scan();
        boolean ended = false;
        for (int i = 0; i < args.size(); i++) {
            ShellWord a = args.get(i);
            String w = a.text;
            if (ended || w.equals("-") || !w.startsWith("-")) {
                s.pos.add(a);
                continue;
            }
            if (w.equals("--")) {
                ended = true;
                continue;
            }
            String lng = longName(w);
            if (lng != null) {
                s.longs.add(lng);
                s.where.put("--" + lng, a.raw);
                String canon = longValue.stream().filter(n -> n.startsWith(lng)).findFirst().orElse(null);
                int eq = w.indexOf('=');
                if (eq >= 0) {
                    s.set("--" + or(canon, lng), a.withText(w.substring(eq + 1)));
                } else if (canon != null) {
                    s.set("--" + canon, get(args, ++i));
                }
                continue;
            }
            List<String> letters = shortLetters(w, value, "");
            for (String c : letters) {
                s.shortSet.add(c);
                s.where.putIfAbsent("-" + c, a.raw);
            }
            String lastLetter = last(letters);
            if (value.contains(lastLetter)) {
                String rest = w.substring(1 + letters.size());
                s.set("-" + lastLetter, !rest.isEmpty() ? a.withText(rest) : get(args, ++i));
            }
        }
        return s;
    }

    static Scan scan(List<ShellWord> args, String value) {
        return scan(args, value, List.of());
    }

    /** {@code s} 에 쓴 긴 옵션이 {@code names} 중 하나인가(getopt_long·argparse 처럼 앞부분도 친다). */
    static boolean hasLong(Scan s, List<String> names) {
        return s.longs.stream().anyMatch(l -> namesOneOf(l, names));
    }

    /** 명령이 하위 명령 앞에 받는 옵션들 뒤의 첫 단어; 그중 모르는 것이 있으면 -1. */
    static int subcommandAt(List<? extends Word> args, List<String> flags, List<String> valued) {
        int i = 0;
        while (i < args.size() && args.get(i).text.startsWith("-")) {
            String w = args.get(i).text;
            if (flags.contains(w)) {
                i++;
            } else if (valued.contains(w)) {
                i += 2;
            } else if (valued.stream().anyMatch(v -> v.startsWith("--") && w.startsWith(v + "="))) {
                i++;
            } else {
                return -1;
            }
        }
        return i;
    }

    @FunctionalInterface
    interface InternalCheck {
        List<VerdictReason> check(List<ShellWord> args, int depth);
    }

    private static final Set<String> GIT_FLEET_READS = Set.of(
            "status", "log", "diff", "show", "rev-parse", "ls-files", "describe", "blame", "annotate", "shortlog", "ls-remote", "cat-file",
            "show-ref", "for-each-ref", "rev-list", "merge-base", "name-rev", "whatchanged", "ls-tree", "count-objects", "var",
            "check-ignore", "check-attr", "verify-commit", "verify-tag", "help", "version", "cherry", "range-diff", "show-branch", "grep");
    private static final List<String> GIT_GLOBAL_FLAGS = List.of("--no-pager", "-P", "--paginate", "-p", "--no-optional-locks", "--bare",
            "--literal-pathspecs", "--glob-pathspecs", "--noglob-pathspecs", "--icase-pathspecs", "--no-replace-objects");

    @FunctionalInterface
    interface Has {
        boolean has(String... ws);
    }

    /** 로컬 하위 명령의 한 형태를 묻게 하는 것: 그렇게 만드는 옵션이나 단어, 이 형태가 돌면 null. */
    @FunctionalInterface
    interface GitLocalCheck {
        String check(Has has, String first);
    }

    private static final GitLocalCheck NONE = (has, first) -> null;

    /**
     * 이 박스의 저장소만 바꾸고 reflog 로 되돌릴 수 있는 git 하위 명령들, 각각 작업을 잃거나 reflog 밖으로 다시 쓰거나 프로그램을 실행하게 하는
     * 옵션과 함께 — 그것들은 묻는다. 여기에도 {@link #GIT_FLEET_READS} 에도 없는 하위 명령은 묻는다: alias 는 셸 명령을 실행할 수 있다.
     */
    private static final Map<String, GitLocalCheck> GIT_LOCAL = gitLocal();

    private static Map<String, GitLocalCheck> gitLocal() {
        Map<String, GitLocalCheck> m = new HashMap<>();
        m.put("add", NONE);
        m.put("commit", NONE);
        m.put("merge", NONE);
        m.put("cherry-pick", NONE);
        m.put("revert", NONE);
        m.put("am", NONE);
        // 저장소 밖에서나 --unsafe-paths 로 apply 는 patch 처럼 아무 파일이나 쓴다; check 뒤의 --apply 는 적용한다.
        m.put("apply", (has, first) -> has.has("--unsafe-paths") ? "--unsafe-paths"
                : has.has("--index", "--cached") || (has.has("--check", "--stat") && !has.has("--apply")) ? null : "apply");
        m.put("mv", (has, first) -> has.has("-f", "--force") ? "option" : null);
        m.put("notes", (has, first) -> "prune".equals(first) ? "prune" : null);
        m.put("init", (has, first) -> has.has("--template") ? "--template" : null);
        m.put("fetch", (has, first) -> has.has("--upload-pack") ? "--upload-pack" : null);
        m.put("pull", (has, first) -> has.has("--upload-pack") ? "--upload-pack" : null);
        m.put("clone", (has, first) -> has.has("--upload-pack", "-u", "--config", "-c", "--template") ? "option" : null);
        m.put("switch", (has, first) -> has.has("-f", "--force", "--discard-changes", "-C", "--force-create") ? "option" : null);
        m.put("branch", (has, first) -> has.has("-D", "-f", "--force", "-M", "-C") ? "option" : null);
        m.put("tag", (has, first) -> has.has("-d", "--delete", "-f", "--force") ? "option" : null);
        m.put("stash", (has, first) -> "drop".equals(first) || "clear".equals(first) ? first : null);
        m.put("worktree", (has, first) -> "remove".equals(first) || "prune".equals(first) ? first : null);
        m.put("reflog", (has, first) -> "expire".equals(first) || "delete".equals(first) ? first : null);
        m.put("reset", (has, first) -> has.has("--hard", "--merge", "--keep") ? "option" : null);
        m.put("rebase", (has, first) -> has.has("-x", "--exec", "-i", "--interactive") ? "option" : null);
        m.put("restore", (has, first) -> has.has("--staged", "-S") && !has.has("--worktree", "-W") ? null : "restore");
        m.put("rm", (has, first) -> has.has("-f", "--force") ? "option" : null);
        m.put("clean", (has, first) -> has.has("-n", "--dry-run") && !has.has("-f", "--force") ? null : "clean");
        m.put("bisect", (has, first) -> "run".equals(first) ? "run" : null);
        return Map.copyOf(m);
    }

    /**
     * 신뢰하는 git 조직: git 호스트(DNS 이름, 포트 없음)와 그 위의 owner 하나. owner 는 글자·숫자·{@code .}·{@code _}·{@code -} 로, 글자나
     * 숫자로 시작하고 끝나므로 다른 경로에 닿지 못한다.
     */
    private static final Pattern GIT_ORG = Pattern.compile(
            "^([A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+)"
                    + "/([A-Za-z0-9](?:[A-Za-z0-9._-]{0,98}[A-Za-z0-9])?)\\z");

    /** 신뢰하는 조직의 저장소 — git 이 그 호스트의 remote 를 받는 세 꼴({@code https://}, {@code ssh://git@}, {@code git@host:}) 어느 것이든. */
    static Pattern trustedRepo(String org) {
        Matcher m = GIT_ORG.matcher(org);
        if (!m.find()) {
            throw new IllegalArgumentException(org);
        }
        String host = Pattern.quote(m.group(1));
        String owner = Pattern.quote(m.group(2));
        return Pattern.compile("^(https://" + host + "/|ssh://git@" + host + "/|git@" + host + ":)" + owner + "/[\\w.-]+/?\\z",
                Pattern.CASE_INSENSITIVE);
    }

    // 지금 도는 판정의 신뢰하는 조직. judgeCommand 만 제 판정 동안 세우고 있던 것을 되돌린다 — 아래 reader 들은 열 겹 넘는 재귀 호출에
    // 깊이만 넘기고, TS 의 모듈 변수와 같은 자리를 스레드마다 따로 둔다.
    private static final ThreadLocal<List<String>> TRUSTED_ORGS = ThreadLocal.withInitial(List::of);

    private static final List<String> CLONE_VALUE_LONG = List.of("origin", "branch", "upload-pack", "reference", "reference-if-able",
            "depth", "shallow-since", "shallow-exclude", "jobs", "separate-git-dir", "config", "template", "filter", "server-option",
            "bundle-uri", "ref-format");
    private static final List<String> FETCH_VALUE_LONG = List.of("depth", "deepen", "shallow-since", "shallow-exclude", "jobs",
            "upload-pack", "server-option", "negotiation-tip", "refmap", "strategy", "strategy-option", "cleanup");

    /** clone 이 이름 붙인 저장소에서 받는 것의 모양만 정하는 옵션. 그 밖의 것 — git 이 나중에 더하는 것도 — 은 묻는다. */
    private static final String CLONE_SHORT_OK = "bonjqv";
    private static final List<String> CLONE_LONG_OK = List.of("depth", "branch", "single-branch", "no-single-branch", "origin",
            "shallow-since", "shallow-exclude", "no-tags", "filter", "sparse", "no-checkout", "jobs", "quiet", "verbose", "progress");

    private static String outsideWhy(String sub) {
        List<String> orgs = TRUSTED_ORGS.get();
        return orgs.isEmpty()
                ? "git " + sub + " 로 코드를 받아요 — 신뢰하는 git 조직이 정해지지 않았고, 받은 코드의 스크립트는 묻지 않고 실행될 수 있어 물어봐요."
                : "git " + sub + " 로 신뢰하는 git 조직(" + String.join(", ", orgs)
                        + ") 밖의 코드를 받아요 — 받은 코드의 스크립트는 묻지 않고 실행될 수 있어 물어봐요.";
    }

    private static final Pattern PATH_LIKE = Pattern.compile("[/:\\\\]");

    private static boolean literal(ShellWord w) {
        return !w.dollar && !w.open && !w.glob && !w.brace;
    }

    /**
     * 신뢰하는 git 조직 밖의 코드를 박스에 들일 수 있는 것 — 거기서 그 스크립트가 묻지 않고 돈다. 다른 곳(로컬 경로 포함)에서의 clone,
     * 받는 것의 모양만 정하는 옵션 밖의 clone; URL 이나 경로를 준 fetch·pull — remote 이름은 박스 자신의 것이고 바꾸는 것은 묻는다.
     */
    static List<VerdictReason> outsideSource(String sub, List<ShellWord> rest) {
        boolean clone = sub.equals("clone");
        Scan s = scan(rest, clone ? "obujc" : "josX", clone ? CLONE_VALUE_LONG : FETCH_VALUE_LONG);
        if (clone) {
            String shortLetter = s.shortSet.stream().filter(c -> !CLONE_SHORT_OK.contains(c)).findFirst().orElse(null);
            String lng = s.longs.stream().filter(l -> !namesOneOf(l, CLONE_LONG_OK)).findFirst().orElse(null);
            String option = shortLetter != null ? s.where.get("-" + shortLetter) : lng != null ? s.where.get("--" + lng) : null;
            if (option != null) {
                return List.of(base(option, "git clone 의 " + option + " 는 이름 붙인 저장소 말고 다른 곳의 코드를 받거나 다른 프로그램을 실행할 수 있어요."));
            }
        }
        ShellWord repo = get(s.pos, 0);
        if (repo == null) {
            return clone ? List.of(base(sub, outsideWhy(sub))) : List.of();
        }
        boolean lit = literal(repo);
        if (!clone && lit && !test(PATH_LIKE, repo.text)) {
            return List.of();
        }
        boolean trusted = lit && TRUSTED_ORGS.get().stream().anyMatch(org -> test(trustedRepo(org), repo.text));
        return trusted ? List.of() : List.of(base(repo.raw, outsideWhy(sub)));
    }

    private static final List<String> GIT_VALUED_GLOBAL = List.of("-C", "--git-dir", "--work-tree", "--namespace");

    /**
     * 사내 박스의 git 은 작업을 잃거나 박스를 떠나거나 프로그램을 실행할 수 있을 때만 묻는다: 읽기나 reflog 가 되돌리는 로컬 변경
     * ({@link #GIT_LOCAL})은 돈다; push·checkout·gc·prune·filter-branch·update-ref·도구·remote, 그리고 모르는 하위 명령은 묻는다.
     */
    static List<VerdictReason> gitInternal(List<ShellWord> args, int depth) {
        int at = subcommandAt(args, GIT_GLOBAL_FLAGS, GIT_VALUED_GLOBAL);
        if (at < 0) {
            ShellWord w = args.stream().filter(a -> a.text.startsWith("-")).findFirst().orElseThrow();
            return List.of(base(w.text, "git 의 " + w.text + " 는 설정이나 실행할 프로그램을 바꿀 수 있어요."));
        }
        ShellWord sub = get(args, at);
        if (sub == null) {
            return List.of();
        }
        List<ShellWord> rest = args.subList(at + 1, args.size());
        ShellWord first = get(rest, 0);
        String t0 = first == null ? null : first.text;
        // 옵션은 getopt 가 읽는 대로 친다: --upload-pack=x 와 긴 이름의 앞부분(--ha)도 그 옵션이고, 짧은 것은 묶음 안에서도 친다(-fd 는 -f 를
        // 품는다). 다른 옵션의 값인 단어도 읽는다: 더 묻는다.
        Has has = ws -> {
            List<String> wanted = List.of(ws);
            List<String> longs = wanted.stream().filter(o -> o.startsWith("--")).map(o -> o.substring(2)).toList();
            return rest.stream().anyMatch(a -> {
                String lng = longName(a.text);
                if (lng != null) {
                    return namesOneOf(lng, longs);
                }
                return or(shortLetters(a.text), List.<String>of()).stream().anyMatch(c -> wanted.contains("-" + c));
            });
        };
        String s = sub.text;
        if (GIT_FLEET_READS.contains(s)) {
            return forbiddenParts(rest, new Forbidden(s.equals("grep") ? "O" : "", List.of("output", "open-files-in-pager"), List.of()),
                    "", "").stream()
                    .map(p -> base(p, "git 의 " + p + " 는 결과를 파일로 쓰거나 다른 프로그램을 실행해요."))
                    .toList();
        }
        GitLocalCheck local = GIT_LOCAL.get(s);
        if (local != null) {
            List<VerdictReason> outside = s.equals("clone") || s.equals("fetch") || s.equals("pull") ? outsideSource(s, rest) : List.of();
            String hit = local.check(has, t0);
            return hit == null ? outside : concat(outside,
                    List.of(base(s, "git " + s + " 의 이 형태(" + hit + ")는 작업을 잃거나 기록을 되돌릴 수 없게 바꾸거나 다른 프로그램을 실행해요.")));
        }
        boolean read = false;
        if (s.equals("remote")) {
            read = rest.isEmpty() || List.of("-v", "--verbose", "show", "get-url").contains(t0);
        } else if (s.equals("config")) {
            read = (has.has("--get", "--get-all", "--get-regexp", "--get-urlmatch", "--list", "-l")
                    || List.of("get", "list").contains(or(t0, "")))
                    && !has.has("--unset", "--unset-all", "--add", "--replace-all", "--rename-section", "--remove-section", "--edit",
                            "-e");
        } else if (s.equals("submodule")) {
            read = rest.isEmpty() || List.of("status", "summary").contains(t0);
        }
        return read ? List.of() : List.of(base(s, "git " + s + " 는 작업을 잃거나, 박스 밖으로 보내거나, 다른 프로그램을 실행할 수 있어요."));
    }

    private static final Set<String> TERRAFORM_READS = Set.of("plan", "show", "output", "validate", "init", "graph", "console", "version",
            "fmt");

    // terraform 은 하위 명령(과 state·workspace·providers 의 다음 단어)으로 판정하지 옵션으로 하지 않는다: 그 뒤에서 셸이 펼치는 인자는
    // 거기 쓸 수 있는 것만 될 수 있어 묻지 않는다.
    /** 쓴 그대로의 terraform 하위 명령의 index; 그렇지 않거나 없으면 {@link Integer#MAX_VALUE}. */
    static int terraformSubAt(List<ShellWord> args) {
        int i = -1;
        for (int k = 0; k < args.size(); k++) {
            if (!args.get(k).text.startsWith("-")) {
                i = k;
                break;
            }
        }
        ShellWord sub = get(args, i);
        return sub == null || sub.dollar || sub.open || sub.glob || sub.brace ? Integer.MAX_VALUE : i;
    }

    /** terraform 은 state 나 실제 자원을 쓸 때만 묻는다 — apply, destroy, import, refresh, state rm/mv/push, taint, force-unlock … */
    static List<VerdictReason> terraformInternal(List<ShellWord> args, int depth) {
        int i = 0;
        while (i < args.size() && args.get(i).text.startsWith("-")) {
            String w = args.get(i).text;
            if (List.of("-help", "--help", "-h", "-version", "--version", "-v").contains(w)) {
                return List.of();
            }
            if (!w.startsWith("-chdir=")) {
                return List.of(base(w, "terraform 의 " + w + " 는 하위 명령 앞에 둘 수 있는 옵션이 아니에요."));
            }
            i++;
        }
        ShellWord sub = get(args, i);
        if (sub == null) {
            return List.of();
        }
        String next = args.subList(i + 1, args.size()).stream().filter(a -> !a.text.startsWith("-")).findFirst().map(a -> a.text)
                .orElse(null);
        if (TERRAFORM_READS.contains(sub.text)) {
            return List.of();
        }
        if (sub.text.equals("state") && List.of("list", "show", "pull").contains(or(next, ""))) {
            return List.of();
        }
        if (sub.text.equals("workspace") && List.of("list", "show").contains(or(next, ""))) {
            return List.of();
        }
        if (sub.text.equals("providers") && (next == null || next.equals("schema"))) {
            return List.of();
        }
        String name = "terraform " + sub.text
                + (next != null && List.of("state", "workspace", "providers").contains(sub.text) ? " " + next : "");
        return List.of(base(sub.text, name + " 는 state 나 실제 자원을 바꿔요."));
    }

    /** ansible 의 값 받는 옵션들 — 값을 옵션으로 읽지 않게. */
    private static final String ANSIBLE_VALUE = "ieflutcTMmaBP";
    private static final List<String> ANSIBLE_LONG_VALUE = List.of("inventory", "extra-vars", "forks", "limit", "tags", "skip-tags",
            "user", "connection", "timeout", "module-path", "module-name", "args", "become-user", "become-method",
            "become-password-file", "private-key", "key-file", "vault-id", "vault-password-file", "connection-password-file",
            "ssh-common-args", "sftp-extra-args", "scp-extra-args", "ssh-extra-args", "start-at-task", "background", "poll", "tree",
            "playbook-dir", "task-timeout");
    private static final List<String> ANSIBLE_BECOME = List.of("become", "become-user", "become-method", "become-password-file",
            "ask-become-pass");
    private static final Set<String> ANSIBLE_READ_MODULES = Set.of("setup", "ping", "stat", "slurp", "find", "command", "shell", "raw",
            "debug", "package_facts", "service_facts", "getent");
    /** command 모듈의 명령 앞에 올 수 있는 free-form 매개변수({@code chdir=/srv ls}). */
    private static final Pattern ANSIBLE_FREE_FORM = Pattern.compile(
            "^(chdir|creates|removes|warn|stdin|stdin_add_newline|strip_empty_ends)=" + NOT_WS + "+" + WS + "+");
    private static final Pattern EXTRA_VARS_ATTACHED = Pattern.compile("^(-e.|--extra-vars=)");
    private static final Pattern BECOME_IN_VARS = Pattern.compile("become|ansible_user\\W*root");
    private static final Pattern ANSIBLE_PREFIX = Pattern.compile("^ansible\\.(builtin|legacy)\\.");

    /** ansible 호출의 extra 변수들, 어디 썼든: {@code -e} 는 여러 번 줄 수 있다. */
    static List<ShellWord> extraVars(List<ShellWord> args) {
        List<ShellWord> out = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String prev = args.get(i - 1).text;
            if (prev.equals("-e") || namesOneOf(or(longName(prev), ""), List.of("extra-vars"))) {
                out.add(args.get(i));
            }
        }
        for (ShellWord a : args) {
            if (test(EXTRA_VARS_ATTACHED, a.text)) {
                out.add(a);
            }
        }
        return out;
    }

    /** 대상에서 root 로 실행: become({@code -b}, {@code -K}, {@code --become…}), extra 변수로 세운 become, 또는 {@code -u root}. */
    static List<VerdictReason> becomeReasons(Scan s, List<ShellWord> args) {
        String shortLetter = s.shortSet.contains("b") ? "b" : s.shortSet.contains("K") ? "K" : null;
        String lng = s.longs.stream().filter(l -> namesOneOf(l, ANSIBLE_BECOME)).findFirst().orElse(null);
        String why = "ansible 의 become(-b)은 대상 박스에서 root 로 실행해요 — sudo 처럼 물어봐요.";
        if (shortLetter != null || lng != null) {
            return List.of(base(shortLetter != null ? s.where.get("-" + shortLetter) : s.where.get("--" + lng), why));
        }
        ShellWord extra = extraVars(args).stream().filter(a -> test(BECOME_IN_VARS, a.text)).findFirst().orElse(null);
        if (extra != null) {
            return List.of(base(extra.raw, why));
        }
        ShellWord user = or(s.value.get("-u"), s.value.get("--user"));
        if (user != null && (user.dollar || user.text.equals("root"))) {
            return List.of(base(user.raw, "ansible 의 -u root 는 대상 박스에 root 로 접속해요."));
        }
        return List.of();
    }

    private static final String JINJA_WHY =
            "ansible 이 펼치는 Jinja 식이에요 — lookup 같은 식은 ansible 을 돌리는 박스에서 명령을 실행해요. 규칙이 읽지 못해 물어봐요.";

    /**
     * 그 안의 Jinja 식이 모두 문자열 리터럴일 때 ansible 이 렌더한 글({@code {{ "{{" }}} 는 {@code {{}); 다른 식·문장·주석이 있으면 null —
     * lookup 은 ansible 이 도는 곳에서 명령을 실행한다, {@code --check} 든 아니든.
     */
    static String literalJinja(String text) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            String open = slice(text, i, i + 2);
            if (open.equals("{%") || open.equals("{#")) {
                return null;
            }
            if (!open.equals("{{")) {
                out.append(text.charAt(i++));
                continue;
            }
            int j = i + 2;
            while (j < text.length() && isJsSpace(text.charAt(j))) {
                j++;
            }
            if (j >= text.length()) {
                return null;
            }
            char q = text.charAt(j);
            if (q != '"' && q != '\'') {
                return null;
            }
            int end = text.indexOf(q, j + 1);
            if (end < 0) {
                return null;
            }
            String lit = text.substring(j + 1, end);
            if (lit.contains("\\")) {
                return null;
            }
            j = end + 1;
            while (j < text.length() && isJsSpace(text.charAt(j))) {
                j++;
            }
            if (!slice(text, j, j + 2).equals("}}")) {
                return null;
            }
            out.append(lit);
            i = j + 2;
        }
        return out.toString();
    }

    static List<VerdictReason> extraVarsJinja(List<ShellWord> args) {
        return extraVars(args).stream().filter(v -> literalJinja(v.text) == null).map(v -> base(v.raw, JINJA_WHY)).toList();
    }

    private static final Pattern DOLLAR_OR_BACKQUOTE = Pattern.compile("[$`]");

    /**
     * ansible 의 command 모듈이 실행하는 단어들, Python shlex 가 나누듯 나누어 셸이 읽게 다시 따옴표를 친 것: 모듈은 셸 없이 돌리므로 그 안의
     * 와일드카드·중괄호·연산자는 아무 뜻이 없다. {@code $}·backquote 가 있거나(모듈이 변수를 펼친다) 따옴표가 열린 채면 null.
     */
    static String commandModuleLine(String text) {
        if (test(DOLLAR_OR_BACKQUOTE, text)) {
            return null;
        }
        List<String> words = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inWord = false;
        Character quote = null;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quote != null && quote == '\'') {
                if (ch == '\'') {
                    quote = null;
                } else {
                    cur.append(ch);
                }
            } else if (quote != null && quote == '"') {
                if (ch == '"') {
                    quote = null;
                } else if (ch == '\\' && i + 1 < text.length() && (text.charAt(i + 1) == '"' || text.charAt(i + 1) == '\\')) {
                    cur.append(text.charAt(++i));
                } else {
                    cur.append(ch);
                }
            } else if (isJsSpace(ch)) {
                if (inWord) {
                    words.add(cur.toString());
                }
                cur.setLength(0);
                inWord = false;
            } else {
                inWord = true;
                if (ch == '\'' || ch == '"') {
                    quote = ch;
                } else if (ch == '\\') {
                    if (i + 1 >= text.length()) {
                        return null;
                    }
                    cur.append(text.charAt(++i));
                } else {
                    cur.append(ch);
                }
            }
        }
        if (quote != null) {
            return null;
        }
        if (inWord) {
            words.add(cur.toString());
        }
        return words.stream().map(w -> "'" + w.replace("'", "'\\''") + "'").collect(Collectors.joining(" "));
    }

    static List<VerdictReason> playbookInternal(List<ShellWord> args, int depth) {
        Scan s = scan(args, ANSIBLE_VALUE, ANSIBLE_LONG_VALUE);
        List<VerdictReason> jinja = extraVarsJinja(args);
        if (s.shortSet.contains("C") || hasLong(s, List.of("check", "syntax-check", "list-hosts", "list-tasks", "list-tags"))) {
            return jinja;
        }
        return concat(jinja, List.of(base("ansible-playbook", "ansible-playbook 은 --check 없이 실행하면 박스를 바꿔요.")));
    }

    /**
     * ad-hoc ansible 호출은 become 이 없고, 문자열 리터럴 말고 Jinja 가 없고, 읽기만 하는 모듈이고 — command·shell·raw 면 — 이 규칙이 돌리는
     * 명령일 때 묻지 않는다. become 은 나머지와 나란히 이름을 대어, {@code -b} 아래의 물음도 root 로 무엇이 돌지 보인다.
     */
    static List<VerdictReason> ansibleInternal(List<ShellWord> args, int depth) {
        Scan s = scan(args, ANSIBLE_VALUE, ANSIBLE_LONG_VALUE);
        return concat(becomeReasons(s, args), extraVarsJinja(args), ansibleRunReasons(s, depth));
    }

    private static final Pattern WORD_VAR = Pattern.compile(NOT_WORD_BEFORE + "var" + NOT_WORD_AFTER);
    private static final Pattern PLAIN_VAR = Pattern.compile("^" + WS + "*var=[A-Za-z_][\\w.]*" + WS + "*\\z");
    private static final Pattern EXECUTABLE = Pattern.compile("^executable=");

    static List<VerdictReason> ansibleRunReasons(Scan s, int depth) {
        ShellWord a = or(s.value.get("-a"), s.value.get("--args"));
        String code = a == null ? "" : literalJinja(a.text);
        if (a != null && code == null) {
            return List.of(base(a.raw, JINJA_WHY));
        }
        ShellWord m = or(s.value.get("-m"), s.value.get("--module-name"));
        if (m != null && m.dollar) {
            return List.of(base(m.raw, EXPANDS_WHY));
        }
        String mod = ANSIBLE_PREFIX.matcher(m != null ? m.text : "command").replaceFirst("");
        // debug 의 var 는 괄호 없이 쓴 Jinja 식이다: 맨 이름만 읽는다.
        if (mod.equals("debug") && test(WORD_VAR, code) && !test(PLAIN_VAR, code)) {
            return List.of(base(a.raw,
                    "ansible debug 의 var 는 괄호 없이 쓴 Jinja 식이에요 — lookup 같은 식은 ansible 을 돌리는 박스에서 명령을 실행해요. 규칙이 읽지 못해 물어봐요."));
        }
        if (s.shortSet.contains("C") || hasLong(s, List.of("check"))) {
            return List.of();
        }
        if (s.shortSet.contains("t") || hasLong(s, List.of("tree"))) {
            return List.of(base(or(or(s.where.get("-t"), s.where.get("--tree")), "-t"), "ansible 의 --tree 는 결과를 파일로 써요."));
        }
        if (!ANSIBLE_READ_MODULES.contains(mod)) {
            return List.of(base(m != null ? m.raw : mod, "ansible 의 " + mod + " 모듈은 박스를 바꿀 수 있어요."));
        }
        if (!List.of("command", "shell", "raw").contains(mod) || a == null) {
            return List.of();
        }
        if (a.dollar) {
            return List.of(base(a.raw, "ansible 로 보낼 명령에 변수가 있어요 — 박스에서 무엇이 실행될지 규칙이 읽지 못해요."));
        }
        String inner = jsTrim(code);
        while (test(ANSIBLE_FREE_FORM, inner)) {
            inner = ANSIBLE_FREE_FORM.matcher(inner).replaceFirst("");
        }
        if (test(EXECUTABLE, inner)) {
            return List.of(base("executable=", "ansible 의 executable= 은 명령을 실행할 셸을 바꿔요."));
        }
        // 줄에 이름을 댄 모듈만: 설정된 기본 모듈은 shell 일 수 있다.
        String line = m != null && mod.equals("command") ? commandModuleLine(inner) : null;
        // 인벤토리가 이름하는 박스들에서, 그쪽의 디렉토리에서 돈다.
        String code1 = or(line, inner);
        return placed(null, () -> internalReasonsAt(code1, depth + 1, false)).stream()
                .map(r -> r.withWhy("ansible 로 실행할 명령: " + r.why()))
                .toList();
    }

    private static final List<String> DOCKER_FLAGS = List.of("-D", "--debug", "--tls", "--tlsverify", "--remote", "-r");
    private static final List<String> DOCKER_VALUED = List.of("-H", "--host", "-c", "--context", "--config", "-l", "--log-level", "--url",
            "--connection", "--root", "--runroot", "--identity");
    private static final Set<String> DOCKER_FLEET_READS = Set.of("ps", "images", "logs", "inspect", "stats", "version", "info", "top",
            "port", "diff", "events", "history", "search");
    private static final Map<String, List<String>> DOCKER_OBJECT_READS = Map.of(
            "image", List.of("ls", "list", "inspect", "history"),
            "container", List.of("ls", "list", "ps", "inspect", "logs", "top", "port", "diff", "stats"),
            "network", List.of("ls", "list", "inspect"),
            "volume", List.of("ls", "list", "inspect"),
            "system", List.of("df", "info", "events"),
            "context", List.of("ls", "list", "show", "inspect"),
            "buildx", List.of("ls", "version", "inspect", "du"),
            "manifest", List.of("inspect"),
            "pod", List.of("ps", "ls", "list", "inspect", "logs", "top", "stats"));
    private static final List<String> COMPOSE_FLAGS = List.of("--compatibility", "--all-resources");
    private static final List<String> COMPOSE_VALUED = List.of("-f", "--file", "-p", "--project-name", "--project-directory",
            "--env-file", "--profile", "--ansi", "--progress", "--parallel");
    private static final List<String> COMPOSE_READS = List.of("ps", "logs", "config", "ls", "images", "top", "version", "port", "events");

    static List<VerdictReason> composeReasons(String name, List<ShellWord> args) {
        int at = subcommandAt(args, COMPOSE_FLAGS, COMPOSE_VALUED);
        if (at < 0) {
            ShellWord w = args.stream().filter(a -> a.text.startsWith("-")).findFirst().orElseThrow();
            return List.of(base(w.text, name + " 의 옵션(" + w.text + ")은 규칙이 읽지 않아요."));
        }
        ShellWord sub = get(args, at);
        if (sub == null || COMPOSE_READS.contains(sub.text)) {
            return List.of();
        }
        return List.of(base(sub.text, name + " " + sub.text + " 는 컨테이너를 만들거나 바꿔요."));
    }

    /** docker·podman 은 읽기 하위 명령(과 {@code <object> ls/inspect})이면 돈다; exec, run, rm, cp, compose up … 은 묻는다. */
    static InternalCheck dockerInternal(String name) {
        return (args, depth) -> {
            int at = subcommandAt(args, DOCKER_FLAGS, DOCKER_VALUED);
            if (at < 0) {
                ShellWord w = args.stream().filter(a -> a.text.startsWith("-")).findFirst().orElseThrow();
                return List.of(base(w.text, name + " 의 하위 명령 앞에 규칙이 읽지 않는 옵션(" + w.text + ")이 있어요."));
            }
            ShellWord sub = get(args, at);
            if (sub == null) {
                return List.of();
            }
            List<ShellWord> rest = args.subList(at + 1, args.size());
            if (DOCKER_FLEET_READS.contains(sub.text)) {
                return List.of();
            }
            if (sub.text.equals("compose")) {
                return composeReasons(name + " compose", rest);
            }
            List<String> reads = DOCKER_OBJECT_READS.get(sub.text);
            if (reads != null && !rest.isEmpty() && reads.contains(rest.get(0).text)) {
                return List.of();
            }
            if (sub.text.equals("exec")) {
                return List.of(base("exec", name + " exec 는 컨테이너 안에서 명령을 실행해요."));
            }
            return List.of(base(sub.text, name + " " + sub.text + " 는 컨테이너나 이미지를 바꿔요."));
        };
    }

    private static final Set<String> SYSTEMCTL_FLEET_READS = Set.copyOf(concatStrings(SYSTEMCTL_READS, List.of("list-unit-files",
            "list-sockets", "list-dependencies", "list-jobs", "list-paths", "list-automounts", "list-machines", "get-default",
            "show-environment", "is-system-running", "help")));

    static List<VerdictReason> systemctlInternal(List<ShellWord> args, int depth) {
        int i = 0;
        while (i < args.size() && SYSTEMCTL_LEADING.contains(args.get(i).text)) {
            i++;
        }
        ShellWord sub = get(args, i);
        if (sub == null) {
            return List.of();
        }
        if (sub.text.startsWith("-")) {
            return List.of(base(sub.text, "systemctl 의 하위 명령 앞에 옵션(" + sub.text + ")이 있어요 — 실행되는 하위 명령이 바뀔 수 있어요."));
        }
        return SYSTEMCTL_FLEET_READS.contains(sub.text) ? systemctlHost(args.subList(i + 1, args.size()))
                : List.of(base(sub.text, "systemctl " + sub.text + " 는 서비스나 시스템 상태를 바꿔요."));
    }

    static List<VerdictReason> serviceInternal(List<ShellWord> args, int depth) {
        ShellWord lastArg = last(args);
        return args.stream().anyMatch(a -> a.text.equals("--status-all")) || (lastArg != null && lastArg.text.equals("status"))
                ? List.of()
                : List.of(base("service", "service 는 서비스를 켜거나 끄거나 다시 시작해요."));
    }

    private static final Map<String, List<String>> GH_READS = Map.ofEntries(
            Map.entry("pr", List.of("view", "list", "diff", "checks", "status")),
            Map.entry("issue", List.of("view", "list", "status")),
            Map.entry("run", List.of("view", "list", "watch")),
            Map.entry("repo", List.of("view", "list")),
            Map.entry("release", List.of("view", "list")),
            Map.entry("workflow", List.of("view", "list")),
            Map.entry("label", List.of("list")),
            Map.entry("auth", List.of("status")),
            Map.entry("gist", List.of("view", "list")),
            Map.entry("cache", List.of("list")),
            Map.entry("secret", List.of("list")),
            Map.entry("variable", List.of("list")),
            Map.entry("ruleset", List.of("view", "list", "check")),
            Map.entry("org", List.of("list")),
            Map.entry("project", List.of("view", "list", "item-list", "field-list")));

    /** gh 는 GitHub 를 읽기만 할 때 돈다: view 나 list, search, GET 인 {@code gh api}. */
    static List<VerdictReason> ghInternal(List<ShellWord> args, int depth) {
        ShellWord g = get(args, 0);
        if (g == null) {
            return List.of();
        }
        if (g.text.startsWith("-")) {
            return List.of("--version", "--help", "-h").contains(g.text) ? List.of()
                    : List.of(base(g.text, "gh 의 옵션(" + g.text + ")은 규칙이 읽지 않아요."));
        }
        if (g.text.equals("status") || g.text.equals("search")) {
            return List.of();
        }
        if (g.text.equals("api")) {
            Scan s = scan(args.subList(1, args.size()), "XfFHpqt",
                    List.of("method", "field", "raw-field", "input", "header", "jq", "template", "hostname", "preview", "cache"));
            ShellWord m = or(s.value.get("-X"), s.value.get("--method"));
            boolean isGet = m == null || (!m.dollar && m.text.toUpperCase(Locale.ROOT).equals("GET"));
            if (m != null && !isGet) {
                return List.of(base(m.raw, "gh api 의 " + m.text + " 요청은 GitHub 에 써요."));
            }
            if (m == null && (s.shortSet.contains("f") || s.shortSet.contains("F") || hasLong(s, List.of("field", "raw-field", "input")))) {
                return List.of(base(or(or(s.where.get("-f"), s.where.get("-F")), "api"), "gh api 에 -f · -F · --input 을 주면 POST 로 보내요."));
            }
            return List.of();
        }
        ShellWord v = get(args, 1);
        if (v != null && GH_READS.getOrDefault(g.text, List.of()).contains(v.text)) {
            return List.of();
        }
        String name = "gh " + g.text + (v != null ? " " + v.text : "");
        return List.of(base(v != null ? v.text : g.text, name + " 는 GitHub 에 쓰거나 토큰 · 비밀값을 보여줄 수 있어요."));
    }

    private static final String CURL_VALUE = "AbcCdDeEFHKmoPQrtTuUwxXyYz";
    private static final List<String> CURL_LONG_VALUE = List.of("data", "data-raw", "data-binary", "data-urlencode", "data-ascii", "form",
            "form-string", "upload-file", "output", "output-dir", "config", "cookie", "cookie-jar", "dump-header", "header", "user",
            "user-agent", "request", "url", "proxy", "max-time", "connect-timeout", "cacert", "cert", "key", "resolve", "json", "referer",
            "write-out", "retry", "trace", "trace-ascii", "libcurl", "etag-save", "hsts", "alt-svc");
    private static final String CURL_SENDS = "dFTOoKcD";
    private static final List<String> CURL_SENDS_LONG = List.of("data", "data-raw", "data-binary", "data-urlencode", "data-ascii", "form",
            "form-string", "upload-file", "output", "output-dir", "remote-name", "remote-name-all", "config", "cookie-jar", "dump-header",
            "json", "trace", "trace-ascii", "libcurl", "etag-save", "hsts", "alt-svc");

    /** curl 의 옵션 중 받은 파일을 쓰는 것. */
    private static final String CURL_WRITES = "ocD";
    private static final List<String> CURL_WRITES_LONG = List.of("output", "cookie-jar", "dump-header", "trace", "trace-ascii", "libcurl",
            "etag-save", "hsts", "alt-svc");
    private static final Pattern READS_FILE = Pattern.compile("^[@$`]");
    private static final Pattern RAW_READS_FILE = Pattern.compile("^[$`]");
    // name=content 나 name@file: = 와 @ 중 먼저 오는 것이 정한다.
    private static final Pattern URLENCODE_READS_FILE = Pattern.compile("^[^=@$`]*[@$`]");

    /**
     * curl 은 가져오기만 할 때 돈다: 보내는 데이터·파일 없음, GET·HEAD 말고 method 없음, 표준 출력·{@code /dev/null}·{@code /tmp} 바로 아래
     * 파일 말고 쓰는 파일 없음 — 거기는 리다이렉션처럼.
     */
    static List<VerdictReason> curlInternal(List<ShellWord> args, int depth) {
        Scan s = scan(args, CURL_VALUE, CURL_LONG_VALUE);
        List<VerdictReason> out = new ArrayList<>();
        // 값마다 친다: 두 번 쓴 옵션은 두 번 쓴다.
        Predicate<String> keepsNothing = key -> valuesOrNull(s, key).stream()
                .allMatch(v -> v != null && ((v.text.equals("-") && !v.dollar) || discardedOrTmp(v)
                        || ((key.equals("-o") || key.equals("--output")) && List.of().equals(fileReasons(v, null, false, true)))));
        // -G 면 데이터는 GET 의 URL 에 query 로 들어간다: URL 이 말하는 것 말고는 아무것도 보내지 않는다 — 값이 파일을 읽거나(@file,
        // name@file) 셸이 그 시작을 정하지 않는 한.
        boolean isGet = s.shortSet.contains("G") || hasLong(s, List.of("get"));
        InQuery inQuery = (key, file) -> isGet && valuesOrNull(s, key).stream().allMatch(v -> v != null && !v.open && !test(file, v.text));
        for (String c : codePoints(CURL_SENDS)) {
            if (!s.shortSet.contains(c) || (CURL_WRITES.contains(c) && keepsNothing.test("-" + c))) {
                continue;
            }
            if (c.equals("d") && inQuery.test("-d", READS_FILE)) {
                continue;
            }
            out.add(base(s.where.get("-" + c), "curl 의 -" + c + " 는 데이터를 보내거나 파일을 써요."));
        }
        for (String l : s.longs) {
            if (!namesOneOf(l, CURL_SENDS_LONG)) {
                continue;
            }
            String canon = CURL_LONG_VALUE.stream().filter(n -> n.startsWith(l)).findFirst().orElse(l);
            if (CURL_WRITES_LONG.contains(canon) && keepsNothing.test("--" + canon)) {
                continue;
            }
            if (List.of("data", "data-ascii", "data-binary").contains(canon) && inQuery.test("--" + canon, READS_FILE)) {
                continue;
            }
            if (canon.equals("data-raw") && inQuery.test("--data-raw", RAW_READS_FILE)) {
                continue;
            }
            if (canon.equals("data-urlencode") && inQuery.test("--data-urlencode", URLENCODE_READS_FILE)) {
                continue;
            }
            out.add(base(s.where.get("--" + l), "curl 의 --" + l + " 는 데이터를 보내거나 파일을 써요."));
        }
        ShellWord m = or(s.value.get("-X"), s.value.get("--request"));
        if (m != null && (m.dollar || !List.of("GET", "HEAD", "OPTIONS").contains(m.text.toUpperCase(Locale.ROOT)))) {
            out.add(base(m.raw, "curl 의 " + m.text + " 요청은 서버에 써요."));
        }
        return out;
    }

    @FunctionalInterface
    private interface InQuery {
        boolean test(String key, Pattern file);
    }

    private static List<ShellWord> valuesOrNull(Scan s, String key) {
        List<ShellWord> v = s.values.get(key);
        if (v != null) {
            return v;
        }
        List<ShellWord> none = new ArrayList<>();
        none.add(null);
        return none;
    }

    /** {@code inline}: 코드를 바로 주는 짧은 글자({@code -c}, {@code -e}). {@code valued}: 다음 단어를 값으로 받는 옵션. */
    record Interpreter(String inline, List<String> longs, List<String> valued) {
    }

    private static final Interpreter SHELL_INTERP = new Interpreter("cs", List.of(), List.of("--rcfile", "--init-file"));
    private static final Interpreter PYTHON = new Interpreter("c", List.of(), List.of("-m", "-W", "-X"));
    /** 그 언어가 {@link #readShell} 이 읽는 언어인 셸들: 쓴 그대로의 {@code -c} 코드는 다른 명령처럼 판정한다. */
    private static final Set<String> POSIX_SHELLS = Set.of("sh", "bash", "dash", "ash");
    private static final Map<String, Interpreter> INTERPRETERS = Map.ofEntries(
            Map.entry("sh", SHELL_INTERP), Map.entry("bash", SHELL_INTERP), Map.entry("dash", SHELL_INTERP), Map.entry("zsh", SHELL_INTERP),
            Map.entry("ksh", SHELL_INTERP), Map.entry("ash", SHELL_INTERP),
            Map.entry("fish", new Interpreter("c", List.of("command"), List.of())),
            Map.entry("python", PYTHON),
            Map.entry("perl", new Interpreter("eE", List.of(), List.of())),
            Map.entry("ruby", new Interpreter("e", List.of(), List.of("-r", "-I"))),
            Map.entry("node", new Interpreter("ep", List.of("eval", "print"), List.of("-r", "--require", "--import"))),
            Map.entry("nodejs", new Interpreter("ep", List.of("eval", "print"), List.of("-r", "--require", "--import"))),
            Map.entry("deno", new Interpreter("", List.of("eval"), List.of())),
            Map.entry("php", new Interpreter("rRBE", List.of("run"), List.of("-c", "-d", "-z"))),
            Map.entry("lua", new Interpreter("e", List.of(), List.of("-l"))));
    private static final Pattern PYTHON_NAME = Pattern.compile("^python[0-9.]*\\z");

    static Interpreter interpreterOf(String name) {
        return INTERPRETERS.get(test(PYTHON_NAME, name) ? "python" : name);
    }

    private static final Pattern SHELL_NO_C_OPTION = Pattern.compile("[sOo]");
    private static final Pattern SIGNED_OPTION = Pattern.compile("^[-+].");
    private static final Pattern SIGNED_CS = Pattern.compile("^[-+][^-]*[cs]");
    private static final Pattern SIGNED_START = Pattern.compile("^[-+]");

    /** bash 가 줄표 하나로도 받는 긴 옵션({@code -login}): 그 안의 {@code o} 는 값을 받는 글자가 아니다. */
    private static final Pattern BASH_LONG_ONE_DASH = Pattern.compile("^-(login|noprofile|noediting|init-file)\\z");

    /**
     * POSIX 셸의 옵션 단어가 값으로 받는 뒤 단어의 수: 묶음 어디에 있든 {@code o}·{@code O} 마다 하나 — {@code -euo pipefail},
     * {@code -oe pipefail}.
     */
    private static int shellValues(String w) {
        if (w.startsWith("--")) {
            return SHELL_INTERP.valued().contains(w) ? 1 : 0;
        }
        if (test(BASH_LONG_ONE_DASH, w)) {
            return w.equals("-init-file") ? 1 : 0;
        }
        return (int) w.chars().filter(c -> c == 'o' || c == 'O').count();
    }

    /** zsh · ksh 의 값을 받는 묶음: {@code o} 뒤에 글자가 있으면 그것이 값이고({@code -oerrexit}), {@code -O} 는 값을 받지 않는다. */
    private static final Pattern OTHER_SHELL_VALUED = Pattern.compile("^[-+][^-oO]*o\\z");

    /** 그것을 이름 댄 옵션의 index 가 주어졌을 때 POSIX 셸의 {@code -c} 코드의 index; 코드를 읽지 않으면 null. */
    static Integer shellCodeIndex(List<ShellWord> args, int at) {
        String option = args.get(at).text;
        if (!option.startsWith("-") || option.startsWith("--") || test(SHELL_NO_C_OPTION, option)) {
            return null;
        }
        int j = at + 1;
        while (j < args.size() && test(SIGNED_OPTION, args.get(j).text)) {
            String w = args.get(j).text;
            if (w.equals("--")) {
                j++;
                break;
            }
            if (test(SIGNED_CS, w)) {
                return null;
            }
            j += 1 + shellValues(w);
        }
        return j;
    }

    /** POSIX 셸의 단어들이 주는 {@code -c} 코드의 index, {@link #interpreterInternal} 이 찾는 대로; 없으면 null. */
    static Integer shellCodeAt(List<ShellWord> args) {
        for (int i = 0; i < args.size(); i++) {
            String w = args.get(i).text;
            if (w.equals("--") || w.equals("-") || !test(SIGNED_START, w)) {
                return null;
            }
            if (!w.startsWith("--") && Arrays.stream(codePoints(w.substring(1))).anyMatch(c -> SHELL_INTERP.inline().contains(c))) {
                return shellCodeIndex(args, i);
            }
            i += shellValues(w);
        }
        return null;
    }

    /**
     * {@code sh -c}·{@code bash -c} 의 코드: 옵션 뒤의 첫 단어. 쓴 그대로의 것 — 확장·와일드카드·중괄호 없음 — 은 다른 명령처럼, 한 겹 깊게
     * 판정한다. 그 밖의 것은 규칙이 읽지 않는 코드로 묻되, 읽을 수 있는 것을 먼저 이름 대어 무엇이 돌지 보인다.
     */
    static List<VerdictReason> shellCodeReasons(String name, List<ShellWord> args, int at, int depth) {
        List<VerdictReason> unread = List.of(inlineReason(name, args.get(at).text));
        Integer j = shellCodeIndex(args, at);
        ShellWord code = j == null ? null : get(args, j);
        if (code == null || code.text.equals("-")) {
            return unread;
        }
        List<VerdictReason> inner = internalReasonsAt(code.text, depth + 1, false).stream()
                .map(r -> r.withWhy(name + " -c 로 실행할 명령: " + r.why()))
                .toList();
        if (code.dollar || code.open || code.glob || code.brace) {
            return oncePerPart(concat(inner, unread));
        }
        return inner;
    }

    private static final Pattern VERSION_OR_HELP = Pattern.compile("^--?(version|help)\\z");

    /**
     * 인터프리터는 스크립트 파일을 받을 때 돈다: 바로 준 코드({@code bash -c}, {@code python3 -c}, {@code perl -e})나 표준 입력에서 읽는 코드
     * ({@code | sh}, {@code python3 -})는 묻는다 — 규칙이 읽지 않는다. {@code python3 -m pip} 은 pip 의 것이다. POSIX 셸의 쓴 그대로의
     * {@code -c} 코드는 예외로 읽는다({@link #shellCodeReasons}).
     */
    static InternalCheck interpreterInternal(String name, Interpreter spec) {
        return (args, depth) -> {
            for (int i = 0; i < args.size(); i++) {
                String w = args.get(i).text;
                if (w.equals("--")) {
                    return get(args, i + 1) == null || test(STDIN_PATH, args.get(i + 1).text) ? List.of(stdinReason(name)) : List.of();
                }
                if (w.equals("-") || test(STDIN_PATH, w)) {
                    return List.of(stdinReason(name));
                }
                if (test(VERSION_OR_HELP, w) || (w.equals("-V") && spec == PYTHON)) {
                    return List.of();
                }
                if (w.startsWith("--")) {
                    if (namesOneOf(or(longName(w), ""), spec.longs())) {
                        return List.of(inlineReason(name, w));
                    }
                    if (spec.valued().contains(w)) {
                        i++;
                    }
                    continue;
                }
                if (w.startsWith("-") || w.startsWith("+")) {
                    if (Arrays.stream(codePoints(w.substring(1))).anyMatch(c -> spec.inline().contains(c))) {
                        return POSIX_SHELLS.contains(name) ? shellCodeReasons(name, args, i, depth) : List.of(inlineReason(name, w));
                    }
                    Matcher valued = PYTHON_VALUED.matcher(w);
                    boolean python = spec == PYTHON && valued.find();
                    if (spec == SHELL_INTERP) {
                        i += POSIX_SHELLS.contains(name) ? shellValues(w) : test(OTHER_SHELL_VALUED, w) ? 1 : 0;
                        continue;
                    }
                    boolean next = python ? valued.group(2).isEmpty() : spec.valued().contains(w);
                    if (python && valued.group(1).equals("m")) {
                        ShellWord word = next ? get(args, i + 1) : null;
                        String module = next ? (word == null ? "" : word.text) : valued.group(2);
                        return List.of("pip", "pip3", "ensurepip").contains(module)
                                ? packageInternal("pip", PIP_READS).check(args.subList(Math.min(i + (next ? 2 : 1), args.size()), args.size()), depth)
                                : List.of();
                    }
                    if (next) {
                        i++;
                    }
                    continue;
                }
                return List.of();
            }
            return List.of(stdinReason(name));
        };
    }

    private static VerdictReason inlineReason(String name, String part) {
        return base(part, name + " 에 코드를 직접 주는 실행이에요 — 무엇을 하는지 규칙이 읽지 않아요.");
    }

    private static VerdictReason stdinReason(String name) {
        return base(name, name + " 가 표준 입력으로 받은 코드를 실행해요 — 무엇을 하는지 규칙이 읽지 않아요.");
    }

    private static final Pattern PACKAGE_VERSION = Pattern.compile("^(-v|-V|--version|--help|-h)\\z");

    /** 패키지 관리자는 읽기만 하는 하위 명령({@code pip list}, {@code npm ls}, {@code apt show})이나 버전이면 돈다. */
    static InternalCheck packageInternal(String name, List<String> reads) {
        return (args, depth) -> {
            ShellWord first = args.stream().filter(a -> !a.text.startsWith("-")).findFirst().orElse(null);
            if (first == null) {
                return args.stream().anyMatch(a -> test(PACKAGE_VERSION, a.text)) ? List.of()
                        : List.of(base(name, name + " 는 패키지를 설치하거나 지워요."));
            }
            if (reads.contains(first.text)) {
                ShellWord secondWord = get(args, args.indexOf(first) + 1);
                String second = secondWord == null ? null : secondWord.text;
                if (first.text.equals("config") && !List.of("get", "list").contains(or(second, ""))) {
                    return List.of(base(first.text, name + " config 는 설정을 바꿔요."));
                }
                if (first.text.equals("audit") && "fix".equals(second)) {
                    return List.of(base("fix", name + " audit fix 는 패키지를 바꿔요."));
                }
                return List.of();
            }
            return List.of(base(first.text, name + " " + first.text + " 는 패키지를 설치하거나 지우거나 바꿔요."));
        };
    }

    private static final List<String> PIP_READS = List.of("list", "show", "freeze", "check", "help", "inspect", "index", "debug", "search",
            "config");
    private static final List<String> NPM_READS = List.of("ls", "list", "ll", "la", "view", "info", "show", "outdated", "help", "root",
            "prefix", "whoami", "ping", "search", "explain", "why", "config", "audit");
    private static final List<String> YARN_READS = List.of("list", "info", "why", "outdated", "config", "help");
    private static final List<String> PNPM_READS = List.of("ls", "list", "why", "outdated", "view", "info", "config", "help", "audit");
    private static final List<String> APT_READS = List.of("list", "show", "search", "policy", "depends", "rdepends", "showsrc", "help");
    private static final List<String> SNAP_READS = List.of("list", "info", "find", "version", "connections", "services", "changes",
            "tasks", "warnings", "help");

    /** 모든 짧은 옵션 묶음의 글자, 더해 옛 꼴의 첫 단어({@code tar xzf}). */
    static String clusterLetters(List<? extends Word> args, boolean oldStyle) {
        StringBuilder b = new StringBuilder();
        if (oldStyle && !args.isEmpty() && !args.get(0).text.startsWith("-")) {
            b.append(args.get(0).text);
        }
        for (Word a : args) {
            if (a.text.startsWith("-") && !a.text.startsWith("--")) {
                b.append(a.text.substring(1));
            }
        }
        return b.toString();
    }

    static List<String> longsOf(List<? extends Word> args) {
        List<String> out = new ArrayList<>();
        for (Word a : args) {
            String l = longName(a.text);
            if (l != null) {
                out.add(l);
            }
        }
        return out;
    }

    private static final List<String> TAR_RUNS = List.of("to-command", "use-compress-program", "checkpoint-action", "info-script",
            "new-volume-script", "rmt-command", "rsh-command");
    private static final List<String> TAR_NOT_LISTING = concatStrings(TAR_RUNS, List.of("extract", "create", "append", "update",
            "delete", "remove-files"));
    private static final Pattern TAR_WRITES = Pattern.compile("[xcruAIF]");

    static List<VerdictReason> tarInternal(List<ShellWord> args, int depth) {
        String letters = clusterLetters(args, true);
        List<String> longs = longsOf(args);
        boolean listing = (letters.contains("t") || longs.stream().anyMatch(l -> namesOneOf(l, List.of("list"))))
                && !test(TAR_WRITES, letters);
        if (listing && longs.stream().noneMatch(l -> namesOneOf(l, TAR_NOT_LISTING))) {
            return List.of();
        }
        return List.of(base("tar", "tar 는 목록 보기(-t) 말고는 파일을 풀어 덮어쓰거나 압축 파일을 써요."));
    }

    private static final Pattern UNZIP_READS = Pattern.compile("[ltZpvz]");

    static List<VerdictReason> unzipInternal(List<ShellWord> args, int depth) {
        return test(UNZIP_READS, clusterLetters(args, false)) ? List.of()
                : List.of(base("unzip", "unzip 은 목록 보기(-l) · 확인(-t) · 출력(-p) 말고는 파일을 풀어 덮어써요."));
    }

    private static final Pattern COMPRESSOR_READS = Pattern.compile("[clt]");

    /** gzip 과 그 친척은 받은 파일을 바꿔 놓는다 — 표준 출력으로, 목록으로, 확인으로, 표준 입력에서만 묻지 않는다. */
    static InternalCheck compressorInternal(String name) {
        return (args, depth) -> {
            String letters = clusterLetters(args, false);
            List<String> longs = longsOf(args);
            long files = args.stream().filter(a -> !a.text.startsWith("-") || a.text.equals("-")).count();
            if (files == 0 || test(COMPRESSOR_READS, letters)
                    || longs.stream().anyMatch(l -> namesOneOf(l, List.of("stdout", "to-stdout", "list", "test")))) {
                return List.of();
            }
            return List.of(base(name, name + " 는 파일을 압축하거나 풀어 원래 파일을 바꿔요."));
        };
    }

    private static final Pattern DPKG_READ_LETTERS = Pattern.compile("[lLsSp]");
    private static final Pattern DPKG_WRITE_LETTERS = Pattern.compile("[irPxXA]");
    private static final List<String> DPKG_READ_LONGS = List.of("list", "listfiles", "status", "search", "print-avail", "get-selections",
            "compare-versions", "version", "print-architecture", "audit");
    private static final List<String> DPKG_WRITE_LONGS = List.of("install", "remove", "purge", "unpack", "configure", "set-selections",
            "clear-selections");

    static List<VerdictReason> dpkgInternal(List<ShellWord> args, int depth) {
        String letters = clusterLetters(args, false);
        List<String> longs = longsOf(args);
        boolean read = test(DPKG_READ_LETTERS, letters) || longs.stream().anyMatch(DPKG_READ_LONGS::contains);
        boolean write = test(DPKG_WRITE_LETTERS, letters) || longs.stream().anyMatch(DPKG_WRITE_LONGS::contains);
        return read && !write ? List.of() : List.of(base("dpkg", "dpkg 는 패키지를 설치하거나 지워요."));
    }

    private static final Pattern MOUNT_ALL = Pattern.compile("[aB]");

    static List<VerdictReason> mountInternal(List<ShellWord> args, int depth) {
        boolean onlyOptions = args.stream().allMatch(a -> {
            if (a.text.startsWith("-")) {
                return true;
            }
            ShellWord prev = get(args, args.indexOf(a) - 1);
            return prev != null && prev.text.equals("-t");
        });
        return onlyOptions && !test(MOUNT_ALL, clusterLetters(args, false)) ? List.of() : List.of(base("mount", "mount 는 파일 시스템을 붙여요."));
    }

    static InternalCheck iptablesInternal(String name) {
        return (args, depth) -> {
            Scan s = scan(args, "tjgiopsdmwW", List.of("table", "jump", "goto", "in-interface", "out-interface", "protocol", "source",
                    "destination", "match", "wait"));
            boolean write = Arrays.stream(codePoints("ADIRFXNPZE")).anyMatch(s.shortSet::contains)
                    || hasLong(s, List.of("append", "delete", "insert", "replace", "flush", "delete-chain", "new-chain", "policy", "zero",
                            "rename-chain"));
            boolean read = s.shortSet.contains("L") || s.shortSet.contains("S") || hasLong(s, List.of("list", "list-rules"));
            return read && !write ? List.of() : List.of(base(name, name + " 는 방화벽 규칙을 바꿔요."));
        };
    }

    /** 첫 positional — 그것이 무엇을 하는지 말하는 명령들에. */
    static ShellWord firstPositional(List<ShellWord> args) {
        return args.stream().filter(a -> !a.text.startsWith("-")).findFirst().orElse(null);
    }

    static InternalCheck readsBy(String name, List<String> reads, String why, boolean none) {
        return (args, depth) -> {
            ShellWord first = firstPositional(args);
            return (first == null && none) || (first != null && reads.contains(first.text)) ? List.of()
                    : List.of(base(first != null ? first.text : name, name + (first != null ? " " + first.text : "") + " " + why));
        };
    }

    private static final List<String> IP_WRITES = List.of("add", "del", "delete", "set", "flush", "change", "replace", "append", "prepend",
            "save", "restore", "exec", "attach", "detach");

    static List<VerdictReason> ipInternal(List<ShellWord> args, int depth) {
        ShellWord w = args.stream().filter(a -> IP_WRITES.contains(a.text) || List.of("-b", "-batch", "--batch").contains(a.text))
                .findFirst().orElse(null);
        return w == null ? List.of() : List.of(base(w.text, "ip " + w.text + " 는 네트워크 설정을 바꾸거나 다른 명령을 실행해요."));
    }

    private static final Pattern SYSCTL_WRITE_SHORT = Pattern.compile("^-[a-zA-Z]*[wp]");
    private static final Pattern SYSCTL_WRITE_LONG = Pattern.compile("^--(write|load|system)");

    static List<VerdictReason> sysctlInternal(List<ShellWord> args, int depth) {
        ShellWord w = args.stream()
                .filter(a -> (!a.text.startsWith("-") && a.text.contains("=")) || test(SYSCTL_WRITE_SHORT, a.text)
                        || test(SYSCTL_WRITE_LONG, a.text))
                .findFirst().orElse(null);
        return w == null ? List.of() : List.of(base(w.text, "sysctl 의 이 인자는 커널 설정을 바꿔요."));
    }

    private static final List<String> CTL_READS = List.of("status", "show", "list-timezones", "list-locales", "list-keymaps",
            "list-x11-keymap-models", "list-x11-keymap-layouts", "list-x11-keymap-variants", "list-x11-keymap-options", "timesync-status",
            "show-timesync", "list-sessions", "list-users", "list-seats", "show-session", "show-user", "show-seat", "session-status",
            "user-status", "seat-status");

    static InternalCheck ctlInternal(String name) {
        return (args, depth) -> {
            List<ShellWord> pos = args.stream().filter(a -> !a.text.startsWith("-")).toList();
            if (pos.isEmpty() || CTL_READS.contains(pos.get(0).text) || (pos.get(0).text.equals("hostname") && pos.size() == 1)) {
                return List.of();
            }
            return List.of(base(pos.get(0).text, name + " " + pos.get(0).text + " 는 시스템 설정을 바꿔요."));
        };
    }

    static List<VerdictReason> crontabInternal(List<ShellWord> args, int depth) {
        Scan s = scan(args, "u");
        return s.shortSet.contains("l") && !s.shortSet.contains("e") && !s.shortSet.contains("r") && !s.shortSet.contains("i")
                && s.pos.isEmpty() ? List.of() : List.of(base("crontab", "crontab 은 예약 작업을 바꿔요."));
    }

    private static final List<String> GCLOUD_READS = List.of("list", "describe", "get-iam-policy", "get-serial-port-output", "read", "info",
            "version", "get-value", "get-guest-attributes", "list-grantable-roles", "tail");
    private static final Pattern GCLOUD_WRITES = Pattern.compile("^(set|add|remove|create|delete|update|patch|deploy|import|export|apply|"
            + "ssh|scp|reset|stop|start|resize|move|attach|detach|enable|disable|print-access-token|print-identity-token|login|"
            + "activate-service-account|revoke|configure-docker|copy-files|rsync|cp|mv|rm|undelete|restore|rollback|cancel|abandon|"
            + "recreate|suspend|resume|use|unset|get-credentials|tunnel|init)");
    private static final Pattern GCLOUD_TOKEN = Pattern.compile("^print-(access|identity)-token\\z");
    private static final Pattern LONG_VERSION_OR_HELP = Pattern.compile("^--(version|help)\\z");

    /** gcloud 는 그 명령이 읽기(list, describe …)이고 변경을 이름 대는 단어가 없을 때 돈다. */
    static List<VerdictReason> gcloudInternal(List<ShellWord> args, int depth) {
        List<ShellWord> pos = args.stream().filter(a -> !a.text.startsWith("-")).toList();
        ShellWord write = pos.stream().filter(a -> test(GCLOUD_WRITES, a.text)).findFirst().orElse(null);
        if (write != null && test(GCLOUD_TOKEN, write.text)) {
            return List.of(base(write.text, "gcloud 의 " + write.text + " 는 이 계정의 권한을 그대로 쓰는 토큰을 만들어요 — 토큰이 어디로 보내지는지 확인해 주세요."));
        }
        if (write != null) {
            return List.of(base(write.text, "gcloud 의 " + write.text + " 는 클라우드 자원이나 자격 증명을 바꾸거나 보여줘요."));
        }
        if (pos.stream().anyMatch(a -> GCLOUD_READS.contains(a.text))) {
            return List.of();
        }
        if (args.stream().anyMatch(a -> test(LONG_VERSION_OR_HELP, a.text))) {
            return List.of();
        }
        ShellWord lastPos = last(pos);
        return List.of(base(lastPos != null ? lastPos.text : "gcloud", "gcloud 의 이 명령은 읽기(list, describe …)인지 규칙이 알 수 없어요."));
    }

    static List<VerdictReason> opensslInternal(List<ShellWord> args, int depth) {
        ShellWord w = args.stream().filter(a -> List.of("-out", "-keyout", "-writerand").contains(a.text)).findFirst().orElse(null);
        return w == null ? List.of() : List.of(base(w.text, "openssl 의 " + w.text + " 는 파일을 써요."));
    }

    /** 다른 명령을 실행하는 명령: 그것이 실행하는 명령의 index({@link Integer}), 없으면 null, 읽지 못하면 그 이유({@link VerdictReason}). */
    @FunctionalInterface
    interface Wrapper {
        Object run(List<ShellWord> args);
    }

    /** 옵션이 끝나는 자리. {@code valued} 의 옵션은 묶음의 끝({@code -vk 5})이나 줄인 긴 이름({@code --sig KILL})이어도 다음 단어를 값으로 받는다. */
    static int skipOptions(List<ShellWord> args, List<String> valued) {
        int i = 0;
        while (i < args.size() && args.get(i).text.startsWith("-") && !args.get(i).text.equals("-")) {
            String w = args.get(i).text;
            if (w.equals("--")) {
                return i + 1;
            }
            if (takesNextWord(w, valued)) {
                i++;
            }
            i++;
        }
        return Math.min(i, args.size());
    }

    private static boolean takesNextWord(String w, List<String> valued) {
        if (w.startsWith("--")) {
            return !w.contains("=") && valued.stream().anyMatch(v -> v.startsWith(w));
        }
        for (int i = 1; i < w.length(); i++) {
            if (valued.contains("-" + w.charAt(i))) {
                return i == w.length() - 1;
            }
        }
        return false;
    }

    /** 옵션이 끝나는 자리, 옵션 가운데 {@code noCommand} 가 있으면 null — 그때 wrapper 는 아무것도 실행하지 않는다. */
    private static Integer optionsUnless(List<ShellWord> args, List<String> valued, Pattern noCommand) {
        int at = skipOptions(args, valued);
        return args.subList(0, at).stream().anyMatch(a -> test(noCommand, a.text)) ? null : (Integer) at;
    }

    private static final Pattern COMMAND_LOOKS_UP = Pattern.compile("^-p*[vV]");
    private static final Pattern IONICE_OF_RUNNING = Pattern.compile("^-t*[pPu]");
    private static final Pattern TIME_WRITES = Pattern.compile("^-[a-zA-Z]*[oa]");
    private static final Pattern ENV_ARGV0 = Pattern.compile("^-[iv0]*a");
    private static final Pattern ENV_SPLIT = Pattern.compile("^-[a-zA-Z]*S");
    private static final Pattern ASSIGNMENT = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*\\+?=");

    private static final List<String> XARGS_TAKES_VALUE = List.of("-I", "-n", "-P", "-L", "-d", "-s", "-a", "-E");

    private static final Pattern PID_OPTION = Pattern.compile("^(-[a-zA-Z]*p|--p)");
    private static final Pattern CHRT_PRIORITY = Pattern.compile("^[0-9]+\\z");
    /** 규칙이 읽는 strace 의 옵션. 밖의 것({@code -o}, {@code -E}, {@code -u}, 긴 이름)은 파일이나 명령에 쓰거나 실행되는 것을 바꿀 수 있다. */
    private static final Pattern STRACE_READ = Pattern.compile("^(--|-[cCdDfFhiknNqrtTvVwxyYzZ]*([eIsSpPabX].*)?)\\z", Pattern.DOTALL);
    private static final Set<String> COMPOUND_HEADS = Set.of("if", "while", "until", "for", "case", "select");

    /** {@link Map#of} 가 받는 열 쌍을 넘어 두 표로 쓴다. */
    private static final Map<String, Wrapper> WRAPPERS = joined(Map.of(
            // coproc NAME while … : 이름 뒤의 복합 명령이 실행된다.
            "coproc", args -> args.size() > 1 && COMPOUND_HEADS.contains(args.get(1).raw)
                    ? base("coproc", "coproc 가 이름을 붙여 실행하는 반복문·조건문은 규칙이 읽지 않아요.") : (Object) 0,
            "flock", args -> {
                int i = skipOptions(args, List.of("-w", "-E", "--timeout", "--wait", "--conflict-exit-code")) + 1;
                if (i >= args.size()) {
                    return null;
                }
                String w = args.get(i).text;
                return w.equals("-c") || w.equals("--command")
                        ? base(w, "flock 의 " + w + " 는 문자열을 명령으로 실행해요 — 규칙이 읽지 않아요.") : (Object) i;
            },
            "taskset", args -> {
                Integer at = optionsUnless(args, List.of(), PID_OPTION);
                return at == null || at >= args.size() ? null : (Object) (at + 1);
            },
            "chrt", args -> {
                Integer at = optionsUnless(args, List.of("-T", "-P", "-D", "--sched-runtime", "--sched-period", "--sched-deadline"), PID_OPTION);
                // 우선순위를 쓰지 않아도 되는 정책이 있다.
                return at != null && at < args.size() && test(CHRT_PRIORITY, args.get(at).text) ? (Object) (at + 1) : at;
            },
            "numactl", args -> skipOptions(args, List.of("-i", "-w", "-p", "-P", "-c", "-N", "-C", "-m", "-S", "-f", "-o", "-L", "-M", "-I",
                    "--interleave", "--weighted-interleave", "--preferred", "--preferred-many", "--cpubind", "--cpunodebind", "--physcpubind",
                    "--membind", "--shm", "--file", "--offset", "--length", "--shmmode", "--shmid")),
            "prlimit", args -> skipOptions(args, List.of("-p", "-o", "--pid", "--output")),
            "strace", args -> {
                int at = skipOptions(args, List.of("-e", "-I", "-s", "-S", "-p", "-P", "-a", "-b", "-X"));
                ShellWord w = args.subList(0, at).stream()
                        .filter(a -> a.text.startsWith("-") && !test(STRACE_READ, a.text)).findFirst().orElse(null);
                return w != null ? base(w.text, "strace 의 " + w.text + " 는 규칙이 읽지 않는 옵션이에요.") : (Object) at;
            }), Map.of(
            "command", args -> optionsUnless(args, List.of(), COMMAND_LOOKS_UP),
            "builtin", args -> skipOptions(args, List.of()),
            "nohup", args -> skipOptions(args, List.of()),
            "setsid", args -> skipOptions(args, List.of()),
            "nice", args -> skipOptions(args, List.of("-n", "--adjustment")),
            "ionice", args -> optionsUnless(args, List.of("-c", "-n", "--class", "--classdata"), IONICE_OF_RUNNING),
            "stdbuf", args -> skipOptions(args, List.of("-i", "-o", "-e", "--input", "--output", "--error")),
            "timeout", args -> {
                int i = skipOptions(args, List.of("-s", "-k", "--signal", "--kill-after"));
                return i < args.size() ? (Object) (i + 1) : null;
            },
            "time", args -> {
                int at = skipOptions(args, List.of("-f", "--format", "-o", "--output"));
                ShellWord w = args.subList(0, at).stream()
                        .filter(a -> test(TIME_WRITES, a.text) || namesOneOf(or(longName(a.text), ""), List.of("output", "append")))
                        .findFirst().orElse(null);
                return w != null ? base(w.text, "time 의 " + w.text + " 는 결과를 파일로 써요.") : (Object) at;
            },
            "env", args -> {
                ShellWord split = args.stream()
                        .filter(a -> test(ENV_SPLIT, a.text) || namesOneOf(or(longName(a.text), ""), List.of("split-string")))
                        .findFirst().orElse(null);
                if (split != null) {
                    return base(split.text, "env 의 -S 는 문자열을 명령으로 나눠 실행해요 — 규칙이 읽지 않아요.");
                }
                int i = skipOptions(args, List.of("-u", "--unset", "-C", "--chdir", "-a", "--argv0"));
                // 부른 이름으로 할 일을 정하는 프로그램이 있다: systemctl 을 poweroff 라는 이름으로 부르면 끈다.
                ShellWord argv0 = args.subList(0, i).stream()
                        .filter(a -> test(ENV_ARGV0, a.text) || namesOneOf(or(longName(a.text), ""), List.of("argv0")))
                        .findFirst().orElse(null);
                if (argv0 != null) {
                    return base(argv0.text, "env 의 " + argv0.text + " 는 프로그램을 다른 이름으로 불러요 — 이름에 따라 하는 일이 달라질 수 있어요.");
                }
                // 홀로 선 - 는 env 가 실행하는 명령이 아니라 -i 다.
                if (i < args.size() && args.get(i).text.equals("-")) {
                    i++;
                }
                int from = i;
                // env 는 셸이 따옴표를 뗀 단어를 읽고, = 앞의 이름은 무엇이든 받는다.
                while (i < args.size() && args.get(i).text.contains("=")) {
                    i++;
                }
                if (i == args.size()) {
                    return null;
                }
                ShellWord changes = firstChanging(args.subList(from, i));
                return changes != null ? base(changes.raw, ENV_PREFIX_WHY).orKind(AskKind.ENV_PREFIX) : (Object) i;
            }));

    private static Map<String, Wrapper> joined(Map<String, Wrapper> some, Map<String, Wrapper> others) {
        Map<String, Wrapper> m = new HashMap<>(some);
        m.putAll(others);
        return Map.copyOf(m);
    }

    /**
     * 명령 앞에 두어도 출력의 모양만 바꾸는 할당: 이름으로 쓴 시간대, UTF-8 이나 C 의 locale.
     *
     * <p>⚠ 이름과 값의 허용 목록이다. 무엇이 실행되는지나 어떻게 읽히는지를 정하는 이름(PATH, LD_PRELOAD, PAGER, GIT_*, BASH_ENV, IFS)은
     * 여기 두지 않는다. 값이 경로면 libc 가 그 파일을 읽고, 옛 문자 집합에는 글자의 둘째 바이트가 backquote 나 역슬래시인 것이 있어 셸이 규칙과
     * 다른 코드를 읽는다.
     */
    private static final List<Pattern> OUTPUT_ONLY = List.of(
            Pattern.compile("^TZ=[A-Za-z][A-Za-z0-9_+-]*(/[A-Za-z0-9_+-]+)*\\z"),
            Pattern.compile("^(LANG|LC_(ALL|CTYPE|COLLATE|MESSAGES|TIME|NUMERIC|MONETARY|PAPER|NAME|ADDRESS|TELEPHONE|MEASUREMENT|"
                    + "IDENTIFICATION))=(C|POSIX|(C|[a-z]{2,3}_[A-Z]{2})\\.(UTF-8|utf8))\\z"));

    /** 할당들 가운데 출력의 모양 말고 다른 것을 바꿀 수 있는 첫째, 없으면 null. */
    private static ShellWord firstChanging(List<ShellWord> assignments) {
        return assignments.stream()
                .filter(w -> !literal(w) || OUTPUT_ONLY.stream().noneMatch(p -> test(p, w.text)))
                .findFirst().orElse(null);
    }

    private static final String PICKS_PROGRAM_WHY = "셸이 이 줄의 나머지에 쓸 환경 변수를 바꿔요 — 뒤의 명령 이름이 다른 프로그램을 실행할 수 있어요.";
    /**
     * 값이 곧 실행할 프로그램이나 코드, 또는 그것을 찾는 곳인 이름. 줄에 남는 할당은 이 이름일 때만 묻는다.
     *
     * <p>⚠ 명령 앞의 할당과 달리 막는 목록이다 — 평범한 변수({@code D=…; …})를 묻지 않으려는 것이라, 빠진 이름은 묻지 않고 지나간다.
     */
    private static final Pattern PICKS_PROGRAM = Pattern.compile("^("
            + "PATH|LD_[A-Z0-9_]+|DYLD_[A-Z0-9_]+|GCONV_PATH|BASH_ENV|ENV|SHELL|PS4|PROMPT_COMMAND|PAGER|"
            + "[A-Z]+_PAGER|MANPAGER|LESSOPEN|LESSCLOSE|EDITOR|VISUAL|BROWSER|[A-Z]+_EDITOR|[A-Z]+_ASKPASS|"
            + "GIT_(SSH|SSH_COMMAND|EXTERNAL_DIFF|EXEC_PATH|TEMPLATE_DIR|PROXY_COMMAND|SEQUENCE_EDITOR|"
            + "CONFIG[A-Z0-9_]*)|RSYNC_RSH|PYTHON(PATH|HOME|STARTUP|BREAKPOINT)|NODE_(OPTIONS|PATH)|PERL5(LIB|"
            + "OPT|DB)|PERLLIB|RUBY(OPT|LIB)|LUA_(PATH|CPATH|INIT)[0-9_]*|PHPRC|PHP_INI_SCAN_DIR|CLASSPATH|"
            + "(JAVA_TOOL|_JAVA|JDK_JAVA)_OPTIONS|ANSIBLE_(CONFIG|LIBRARY|BECOME[A-Z_]*|[A-Z_]+_PLUGINS)|"
            + "TF_CLI_[A-Z0-9_a-z]+"
            + ")\\z");
    /** 이름을 인자로 받아 셸의 변수로 두는 명령. */
    private static final Set<String> DECLARES = Set.of("export", "declare", "typeset", "readonly", "local", "unset", "read", "mapfile",
            "readarray", "getopts");
    private static final Pattern DECLARE_REFERENCE = Pattern.compile("^-[a-zA-Z]*n");
    private static final Pattern NAME_END = Pattern.compile("[+\\[=].*\\z", Pattern.DOTALL);

    /** 이 단어가 두는 이름이 무엇이 실행될지를 고르는가 — 이름을 셸이 정하면 그렇다고 본다. */
    private static boolean picksProgram(ShellWord w) {
        String name = NAME_END.matcher(w.text).replaceFirst("");
        return test(PICKS_PROGRAM, name) || (w.dollar && test(DOLLAR_OR_BACKQUOTE, name)) || (w.brace && name.contains("{"));
    }

    /** 줄의 나머지에 남는, 무엇이 실행될지를 고르는 변수를 두는 단어, 없으면 null. */
    private static ShellWord persistentPick(String name, List<ShellWord> args) {
        if (name.equals("printf")) {
            int v = IntStream.range(0, args.size()).filter(i -> args.get(i).text.equals("-v")).findFirst().orElse(args.size());
            return args.stream().skip(v + 1L).limit(1).filter(CommandRules::picksProgram).findFirst().orElse(null);
        }
        if (!DECLARES.contains(name)) {
            return null;
        }
        // 이름 참조(-n)는 다른 이름으로 PATH 를 바꾸는 길이다. export 의 -n 은 내보내기를 그만두는 것이다.
        boolean names = List.of("declare", "typeset", "local").contains(name);
        return args.stream().filter(a -> picksProgram(a) || (names && test(DECLARE_REFERENCE, a.text))).findFirst().orElse(null);
    }

    /** 사내 박스에서 늘 묻는 명령의 종류들, 사람이 읽는 말과 함께. */
    private record AlwaysAsked(AskKind kind, String does, List<String> names) {
    }

    private static final List<AlwaysAsked> ASK_KINDS = List.of(
            new AlwaysAsked(AskKind.PRIVILEGE, "권한을 바꿔 실행해요", List.of("sudo", "sudoedit", "su", "doas", "pkexec", "runuser", "sg", "setpriv", "chroot",
                    "nsenter", "unshare", "capsh", "gosu", "su-exec")),
            new AlwaysAsked(AskKind.FILES, "파일을 지우거나 덮어쓰거나 옮기거나 권한을 바꿔요", List.of("rm", "rmdir", "unlink", "mv", "cp", "dd", "truncate", "shred",
                    "ln", "link", "chmod", "chown", "chgrp", "chattr", "setfacl", "chcon", "restorecon", "setcap", "install", "rsync", "tee",
                    "sponge", "patch", "rename", "prename", "mknod", "cpio", "fallocate")),
            new AlwaysAsked(AskKind.EDITOR, "파일을 고쳐 쓰는 편집기예요", List.of("vi", "vim", "nvim", "nano", "emacs", "ed", "ex", "pico", "joe", "mcedit")),
            new AlwaysAsked(AskKind.PROCESS, "프로세스를 멈추거나 시스템을 다시 시작하거나 예약해요", List.of("kill", "pkill", "killall", "reboot", "shutdown", "halt",
                    "poweroff", "init", "telinit", "at", "batch", "atrm")),
            new AlwaysAsked(AskKind.PACKAGES, "패키지를 설치하거나 지워요", List.of("apt-get", "aptitude", "npx")),
            new AlwaysAsked(AskKind.DISK, "디스크나 파일 시스템을 바꿔요", List.of("umount", "fdisk", "sfdisk", "gdisk", "parted", "wipefs", "mkswap", "swapon",
                    "swapoff", "losetup", "blkdiscard", "mdadm", "cryptsetup", "resize2fs", "tune2fs", "e2fsck", "xfs_repair", "mke2fs")),
            new AlwaysAsked(AskKind.ACCOUNTS, "계정이나 비밀번호를 바꿔요", List.of("useradd", "userdel", "usermod", "groupadd", "groupdel", "groupmod", "gpasswd",
                    "adduser", "deluser", "addgroup", "delgroup", "chsh", "chfn", "passwd", "chpasswd", "chage", "newusers", "vipw", "vigr",
                    "visudo")),
            new AlwaysAsked(AskKind.REMOTE, "다른 곳에 접속하거나 데이터를 보내거나 받아 써요", List.of("ssh", "scp", "sftp", "nc", "ncat", "netcat", "socat", "telnet",
                    "ftp", "lftp", "wget", "aria2c", "ssh-copy-id")),
            new AlwaysAsked(AskKind.RUNS_OTHER, "다른 명령을 실행해요 — 무엇을 실행할지 규칙이 읽지 않아요", List.of("eval", "exec", "source", ".", "xargs", "parallel",
                    "watch", "busybox", "expect", "script", "systemd-run", "systemd-inhibit", "setarch", "linux32", "linux64", "ltrace",
                    "valgrind", "unbuffer", "fakeroot", "runcon", "cgexec", "xvfb-run", "dbus-run-session", "start-stop-daemon")),
            new AlwaysAsked(AskKind.DATABASE, "데이터베이스에 쓸 수 있어요 — 무엇을 실행할지 규칙이 읽지 않아요", List.of("psql", "mysql", "mariadb", "sqlite3", "redis-cli",
                    "mongo", "mongosh", "clickhouse-client", "cqlsh")),
            new AlwaysAsked(AskKind.SECRETS, "비밀값을 풀거나 키를 만들어요", List.of("sops", "age", "ansible-vault", "ssh-keygen", "ssh-add")),
            new AlwaysAsked(AskKind.DEPLOY, "박스를 바꾸는 배포 도구예요", List.of("ansible-galaxy", "ansible-pull", "ansible-console", "iptables-restore",
                    "ip6tables-restore")));
    private static final Map<String, AlwaysAsked> ASK_ALWAYS = askAlways();
    private static final Pattern ASK_ALWAYS_PATTERN = Pattern.compile(
            "^((mkfs|fsck)(\\..+)?|(lv|vg|pv)(create|remove|extend|reduce|resize|change|rename|move))\\z");

    private static Map<String, AlwaysAsked> askAlways() {
        Map<String, AlwaysAsked> m = new HashMap<>();
        for (AlwaysAsked kind : ASK_KINDS) {
            for (String n : kind.names()) {
                m.put(n, kind);
            }
        }
        return Map.copyOf(m);
    }

    /** 사내 박스에서 인자로 판정하는 명령들(읽기 전용 목록 자체의 제약 밖에서). */
    private static final Map<String, InternalCheck> INTERNAL_CHECKS = internalChecks();

    private static Map<String, InternalCheck> internalChecks() {
        Map<String, InternalCheck> m = new HashMap<>();
        m.put("git", CommandRules::gitInternal);
        m.put("terraform", CommandRules::terraformInternal);
        m.put("ansible", CommandRules::ansibleInternal);
        m.put("ansible-playbook", CommandRules::playbookInternal);
        m.put("docker", dockerInternal("docker"));
        m.put("podman", dockerInternal("podman"));
        m.put("docker-compose", (args, depth) -> composeReasons("docker-compose", args));
        m.put("systemctl", CommandRules::systemctlInternal);
        m.put("service", CommandRules::serviceInternal);
        m.put("gh", CommandRules::ghInternal);
        m.put("curl", CommandRules::curlInternal);
        m.put("tar", CommandRules::tarInternal);
        m.put("unzip", CommandRules::unzipInternal);
        for (String n : List.of("gzip", "gunzip", "bzip2", "bunzip2", "xz", "unxz", "zstd", "unzstd", "lz4", "unlz4", "lzma", "unlzma")) {
            m.put(n, compressorInternal(n));
        }
        m.put("dpkg", CommandRules::dpkgInternal);
        m.put("apt", packageInternal("apt", APT_READS));
        m.put("snap", packageInternal("snap", SNAP_READS));
        m.put("pip", packageInternal("pip", PIP_READS));
        m.put("pip3", packageInternal("pip3", PIP_READS));
        m.put("npm", packageInternal("npm", NPM_READS));
        m.put("yarn", packageInternal("yarn", YARN_READS));
        m.put("pnpm", packageInternal("pnpm", PNPM_READS));
        m.put("mount", CommandRules::mountInternal);
        for (String n : List.of("iptables", "ip6tables", "iptables-legacy", "ip6tables-legacy", "iptables-nft", "ip6tables-nft")) {
            m.put(n, iptablesInternal(n));
        }
        m.put("nft", readsBy("nft", List.of("list", "monitor", "describe"), "는 방화벽 규칙을 바꿔요.", false));
        m.put("ufw", readsBy("ufw", List.of("status", "show", "version", "app"), "는 방화벽 규칙을 바꿔요.", false));
        m.put("ip", CommandRules::ipInternal);
        m.put("sysctl", CommandRules::sysctlInternal);
        for (String n : List.of("hostnamectl", "timedatectl", "localectl", "loginctl")) {
            m.put(n, ctlInternal(n));
        }
        m.put("crontab", CommandRules::crontabInternal);
        m.put("gcloud", CommandRules::gcloudInternal);
        m.put("gsutil", readsBy("gsutil", List.of("ls", "cat", "du", "stat", "hash", "version", "help"), "는 저장소의 파일을 바꿔요.", false));
        m.put("openssl", CommandRules::opensslInternal);
        m.put("perf", readsBy("perf", List.of("list", "report", "annotate", "diff", "evlist", "top", "version", "help"),
                "는 다른 명령을 실행할 수 있어요 — 무엇을 실행할지 규칙이 읽지 않아요.", true));
        return Map.copyOf(m);
    }

    /** {@link #INTERNAL_CHECKS} 의 명령이 물을 때의 종류. */
    private static final Map<String, AskKind> CHECK_KINDS = checkKinds();

    private static Map<String, AskKind> checkKinds() {
        Map<String, AskKind> m = new HashMap<>();
        BiConsumer<AskKind, String> put = (kind, names) -> Arrays.stream(names.split(" ")).forEach(n -> m.put(n, kind));
        put.accept(AskKind.GIT, "git");
        put.accept(AskKind.GITHUB, "gh");
        put.accept(AskKind.CURL, "curl");
        put.accept(AskKind.DEPLOY, "terraform ansible ansible-playbook");
        put.accept(AskKind.CONTAINER, "docker podman docker-compose");
        put.accept(AskKind.SERVICE, "systemctl service");
        put.accept(AskKind.ARCHIVE, "tar unzip gzip gunzip bzip2 bunzip2 xz unxz zstd unzstd lz4 unlz4 lzma unlzma");
        put.accept(AskKind.PACKAGES, "dpkg apt snap pip pip3 npm yarn pnpm");
        put.accept(AskKind.DISK, "mount");
        put.accept(AskKind.NETWORK, "iptables ip6tables iptables-legacy ip6tables-legacy iptables-nft ip6tables-nft nft ufw ip");
        put.accept(AskKind.SYSTEM, "sysctl hostnamectl timedatectl localectl loginctl crontab");
        put.accept(AskKind.CLOUD, "gcloud gsutil");
        put.accept(AskKind.FILES, "openssl");
        put.accept(AskKind.WRAPPER, "perf");
        return Map.copyOf(m);
    }

    private static final int MAX_DEPTH = 4;
    private static final List<String> RESERVED_LEADING = List.of("!", "if", "then", "else", "elif", "do", "while", "until");

    private static List<ShellWord> withoutReservedLeading(List<ShellWord> words) {
        int k = 0;
        while (k < words.size() && RESERVED_LEADING.contains(words.get(k).raw)) {
            k++;
        }
        return words.subList(k, words.size());
    }

    /**
     * 한 단순 명령의 단어들에 대한 묻는 목록의 이유 — 목록에 든 것이 없으면 없다. {@code stdinRead}: 그 표준 입력이 본문을 코드로 판정하는
     * here-document 다({@link #heredocReasons}).
     */
    static List<VerdictReason> wordsReasons(List<ShellWord> words, int depth, boolean tmp, boolean stdinRead) {
        if (depth > MAX_DEPTH) {
            return List.of(base(words.isEmpty() ? "" : words.get(0).raw, DEEP_WHY).orKind(AskKind.WRAPPER));
        }
        // 복합 명령을 시작하는 예약어: 그 뒤의 명령이 실행된다.
        List<ShellWord> ws = withoutReservedLeading(words);
        if (ws.isEmpty()) {
            return List.of();
        }
        // 반복문·case 의 머리와 그것을 닫는 단어는 아무것도 실행하지 않는다.
        if (List.of("for", "select").contains(ws.get(0).raw) && ws.size() > 1 && picksProgram(ws.get(1))) {
            return List.of(base(ws.get(1).raw, PICKS_PROGRAM_WHY).orKind(AskKind.ENV_SET));
        }
        if (List.of("for", "case", "select", "function").contains(ws.get(0).raw)
                || (ws.size() == 1 && List.of("fi", "done", "esac").contains(ws.get(0).raw))) {
            return ws.stream().anyMatch(CommandRules::namesPipe) ? List.of(base("<(", PROC_SUBST_WHY).orKind(AskKind.SUBSTITUTION)) : List.of();
        }
        int k = 0;
        while (k < ws.size() && test(ASSIGNMENT, ws.get(k).raw)) {
            k++;
        }
        if (k == ws.size()) {
            return ws.stream().filter(CommandRules::picksProgram).limit(1)
                    .map(w -> base(w.raw, PICKS_PROGRAM_WHY).orKind(AskKind.ENV_SET)).toList();
        }
        ShellWord changes = firstChanging(ws.subList(0, k));
        if (changes != null) {
            return List.of(base(changes.raw, ENV_PREFIX_WHY).orKind(AskKind.ENV_PREFIX));
        }
        ShellWord first = ws.get(k);
        List<ShellWord> args = ws.subList(k + 1, ws.size());
        // 검사({@code [ -f x ]}, {@code [[ … ]]})는 아무것도 실행하지 않는다; 그 괄호는 와일드카드가 아니다.
        if (first.raw.equals("[") || first.raw.equals("[[")) {
            return List.of();
        }
        if (first.dollar || first.glob || first.brace) {
            return List.of(base(first.raw, NAME_EXPANDS_WHY).orKind(AskKind.EXPANSION));
        }
        String name = first.text.substring(first.text.lastIndexOf('/') + 1);
        ShellWord picks = persistentPick(name, args);
        if (picks != null) {
            return List.of(base(picks.raw, PICKS_PROGRAM_WHY).orKind(AskKind.ENV_SET));
        }
        Wrapper wrapper = WRAPPERS.get(name);
        if (wrapper != null) {
            Object at = wrapper.run(args);
            if (at == null || (at instanceof Integer n && n >= args.size())) {
                return List.of();
            }
            if (at instanceof VerdictReason reason) {
                return List.of(reason.orKind(AskKind.WRAPPER));
            }
            // {@code env -C} 는 다른 디렉토리에서 실행한다.
            List<ShellWord> own = args.subList(0, (Integer) at);
            Place here = PLACE.get();
            boolean moved = here != null && name.equals("env")
                    && own.stream().anyMatch(a -> test(ENV_CHDIR, a.text) || namesOneOf(or(longName(a.text), ""), List.of("chdir")));
            return placed(moved ? here.in(null) : here,
                    () -> wordsReasons(args.subList((Integer) at, args.size()), depth + 1, tmp, false));
        }
        if (args.stream().anyMatch(CommandRules::namesPipe) && !PIPE_READERS.contains(name)) {
            return List.of(base("<(", PROC_SUBST_WHY).orKind(AskKind.SUBSTITUTION));
        }
        List<VerdictReason> files = PLACE.get() == null || !first.raw.equals(name) ? null : switch (name) {
            case "tee" -> teeReasons(args);
            case "cp", "mv" -> tmp ? null : copyReasons(name.equals("mv"), args);
            case "sed" -> sedInPlaceReasons(args);
            default -> null;
        };
        if (files != null) {
            return kinded(AskKind.FILES, files);
        }
        AlwaysAsked always = ASK_ALWAYS.get(name);
        if (always == null && test(ASK_ALWAYS_PATTERN, name)) {
            always = ASK_ALWAYS.get("fdisk");
        }
        if (always != null) {
            return List.of(base(first.raw, name + " 는 " + always.does() + ".").orKind(alwaysKind(always, name, args)));
        }
        Interpreter interp = interpreterOf(name);
        boolean readsBody = stdinRead && POSIX_SHELLS.contains(name) && shellTakesNoCode(args);
        InternalCheck check = INTERNAL_CHECKS.get(name);
        if (check == null) {
            check = readsBody ? (a, d) -> List.of() : interp != null ? interpreterInternal(name, interp) : null;
        }
        CommandRule listed = READ_ONLY_COMMANDS.get(name);
        // /tmp 아래 파일을 경로로 실행하거나 — 줄이 /tmp 를 가리키면 — 목록 밖의 명령, 또는 /tmp 일 수 있는 디렉토리에 상대적인 경로로 실행한 파일.
        boolean relative = first.text.contains("/") && !first.text.startsWith("/");
        List<VerdictReason> fromTmp = mentionsTmp(first) || (tmp && ((listed == null && !RUNS_NO_FILE.contains(name)) || relative))
                ? List.of(base(first.raw, TMP_WHY).orKind(AskKind.TMP))
                : List.of();
        if (check == null && (listed == null || !listed.constrained())) {
            return fromTmp;
        }
        // 옵션으로 판정하는 명령: 셸이 펼치는 인자는 문자열에 없는 옵션이 될 수 있다.
        int terraformAt = name.equals("terraform") ? terraformSubAt(args) : Integer.MAX_VALUE;
        List<VerdictReason> expanding = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            ShellWord a = args.get(i);
            if ((a.open || a.glob || a.brace) && !(name.equals("terraform") && i > terraformAt)) {
                expanding.add(base(a.raw, a.glob && !a.dollar ? GLOB_WHY : EXPANDS_WHY).orKind(AskKind.EXPANSION));
            }
        }
        AskKind kind = interp != null ? AskKind.INLINE_CODE : CHECK_KINDS.getOrDefault(name, AskKind.READ_OPTION);
        return concat(fromTmp, expanding, kinded(kind, check != null ? check.check(args, depth) : listed.check().check(args)));
    }

    private static final Pattern ENV_CHDIR = Pattern.compile("^-[a-zA-Z0-9]*C");

    /** POSIX 셸의 단어들이 {@code -c} 코드를 주지 않는가: 스크립트 파일이나 표준 입력이 담은 것을 실행한다. */
    static boolean shellTakesNoCode(List<ShellWord> args) {
        for (int i = 0; i < args.size(); i++) {
            String w = args.get(i).text;
            if (w.equals("--") || w.equals("-") || !test(SIGNED_START, w)) {
                return true;
            }
            if (!w.startsWith("--") && w.substring(1).contains("c")) {
                return false;
            }
            i += shellValues(w);
        }
        return true;
    }

    private static final String HEREDOC_EXPANDS_WHY = "여러 줄 입력(<<)의 끝 표시에 따옴표가 없어요 — 내용 속 $ · ` · \\ 를 셸이 펼쳐 실행할 수 있어요.";

    /** 표준 입력이 데이터일 뿐인 필터: 거기 주는 here-document 는 {@code cat file |} 로 넘기는 것과 같다. */
    private static final Set<String> HEREDOC_READERS = Set.of("cat", "head", "tail", "wc", "cut", "tr", "paste", "sort", "uniq", "grep",
            "egrep", "fgrep", "sed", "awk", "gawk", "mawk", "nawk", "jq");

    private static String heredocToWhy(String name) {
        return name + " 가 여러 줄 입력(<<)을 받아요 — 그 내용으로 무엇을 하는지 규칙이 읽지 않아요.";
    }

    /** 단순 명령의 here-document 를 받는 명령, 쓴 그대로 — 복합 명령의 예약어와 앞의 할당 뒤; 없거나 이름이 쓴 그대로가 아니면 null. */
    static ShellWord heredocTaker(SimpleCommand c) {
        ShellWord first = withoutReservedLeading(c.words).stream().filter(w -> !test(ASSIGNMENT, w.raw)).findFirst().orElse(null);
        return first == null || first.dollar || first.glob || first.brace ? null : first;
    }

    /** 경로 없이 이름을 댄 POSIX 셸인 here-document 받는 명령 — 그 본문을 코드로 실행할 수 있다. */
    static String heredocShell(SimpleCommand c) {
        ShellWord t = heredocTaker(c);
        return t != null && POSIX_SHELLS.contains(t.text) ? t.text : null;
    }

    /**
     * 단순 명령의 here-document 들이 주는 이유. 셸이 펼치는 본문은 받는 명령이 없어도 묻는다. 그 밖의 본문은 필터에는 데이터,
     * POSIX 셸에는 코드 — 다른 명령줄처럼 한 겹 깊게 판정한다. 그 밖의 받는 명령과 묶음은 이름 대어 묻는다: 본문으로 무엇을 하는지는 그것의 일이다.
     */
    static List<VerdictReason> heredocReasons(SimpleCommand c, int depth, boolean tmp) {
        List<Redirect> docs = c.redirects.stream().filter(rd -> test(HEREDOC_OP, rd.op)).toList();
        if (docs.isEmpty()) {
            return List.of();
        }
        ShellWord taker = heredocTaker(c);
        String shell = heredocShell(c);
        List<VerdictReason> out = new ArrayList<>();
        for (Redirect rd : docs) {
            if (rd.body == null) {
                out.add(base("<<", HEREDOC_EXPANDS_WHY).orKind(AskKind.HEREDOC));
                continue;
            }
            if (taker == null) {
                // 받는 명령이 없으면 본문은 버려지고, 셸이 이름을 정하는 명령은 그것으로 묻는다.
                if (c.words.isEmpty() && c.closes != null) {
                    out.add(base(c.closes, heredocToWhy(c.closes)).orKind(AskKind.HEREDOC));
                }
                continue;
            }
            // tee 의 것은 그것이 쓰는 파일과 함께 판정한다.
            if (HEREDOC_READERS.contains(taker.text) || (taker.text.equals("tee") && PLACE.get() != null)) {
                continue;
            }
            if (shell == null) {
                out.add(base(taker.raw, heredocToWhy(taker.text)).orKind(AskKind.HEREDOC));
                continue;
            }
            for (VerdictReason x : internalReasonsAt(rd.body, depth + 1, tmp)) {
                out.add(x.withWhy(shell + " 가 여러 줄 입력으로 받아 실행할 명령: " + x.why()));
            }
        }
        return out;
    }

    private static final Pattern STDIN_REDIRECT = Pattern.compile("^0?<");
    private static final Pattern STDIN_HEREDOC = Pattern.compile("^0?<<-?\\z");

    /** POSIX 셸의 표준 입력이, 입력 리다이렉션 중 마지막으로, 본문을 읽는 here-document 인가. */
    static boolean stdinIsReadBody(SimpleCommand c) {
        Redirect lastIn = last(c.redirects.stream().filter(rd -> test(STDIN_REDIRECT, rd.op)).toList());
        return lastIn != null && test(STDIN_HEREDOC, lastIn.op) && lastIn.body != null && heredocShell(c) != null;
    }

    /** 이름한 파일을 읽기만 하는 명령들: 프로세스 치환이 찍는 것은 이들에게 데이터다. 다른 명령은 그것을 코드로 실행할 수 있다. */
    private static final Set<String> PIPE_READERS = Set.of("cat", "head", "tail", "wc", "cmp", "diff", "comm", "join", "paste", "cut", "nl", "tac",
            "column", "sort", "uniq", "grep", "egrep", "fgrep", "sed", "awk", "gawk", "mawk", "nawk", "jq", "md5sum", "sha1sum", "sha256sum");

    private static boolean namesPipe(ShellWord w) {
        return w.raw.startsWith("<(");
    }

    /** 읽기 전용 목록 밖에서, 받은 파일을 실행하지도 읽지도 않는 명령 — 경로는 그들에게 이름일 뿐이다. */
    private static final List<String> RUNS_NO_FILE = List.of("mkdir", "touch", "sleep", "true", "false", ":", "test");

    /** 나머지 줄이 도는 디렉토리를 바꾸는 명령. */
    private static final List<String> CHDIRS = List.of("cd", "pushd", "popd");
    /** 대상을 읽는 리다이렉션: 입력, here-string, 읽고 쓰려 연 것. */
    private static final Pattern READ_REDIRECT = Pattern.compile("^[0-9]*(<|<>|<<<)\\z");
    private static final Pattern DIR_STACK = Pattern.compile("^~[-+]");

    /**
     * 줄의 명령 하나가 쓰는 파일로서가 아니게 /tmp 를 가리키는가: 읽는 리다이렉션; 할당, 반복문의 단어; {@code cd} 가 들어가는 디렉토리(또는
     * 셸이 정하는 것); 실행되는 것의 이름; 읽기 전용 목록 밖 명령의 모든 인자 — 다만 POSIX 셸의 {@code -c} 코드·ansible 의 command·shell·raw
     * 모듈이 받는 코드·POSIX 셸이 받는 here-document 본문(제 줄로 읽는다)·curl 이 쓰는 파일(리다이렉션으로 판정한다)은 빼고.
     */
    static boolean namesTmp(SimpleCommand c) {
        if (c.redirects.stream().anyMatch(rd -> test(READ_REDIRECT, rd.op) && mentionsTmp(rd.target))) {
            return true;
        }
        return wordsNameTmp(c.words);
    }

    static boolean wordsNameTmp(List<ShellWord> words) {
        List<ShellWord> ws = withoutReservedLeading(words);
        if (ws.isEmpty()) {
            return false;
        }
        if (List.of("for", "case", "select").contains(ws.get(0).raw)) {
            return ws.stream().anyMatch(CommandRules::mentionsTmp);
        }
        int k = 0;
        while (k < ws.size() && test(ASSIGNMENT, ws.get(k).raw)) {
            if (mentionsTmp(ws.get(k++))) {
                return true;
            }
        }
        if (k == ws.size()) {
            return false;
        }
        ShellWord first = ws.get(k);
        List<ShellWord> args = ws.subList(k + 1, ws.size());
        if (mentionsTmp(first)) {
            return true;
        }
        String name = first.text.substring(first.text.lastIndexOf('/') + 1);
        if (CHDIRS.contains(name)) {
            return name.equals("popd") || args.stream().anyMatch(a -> a.dollar || a.open || a.glob || a.brace || a.text.equals("-")
                    || test(DIR_STACK, a.text) || mentionsTmp(a));
        }
        Wrapper wrapper = WRAPPERS.get(name);
        if (wrapper != null) {
            Object at = wrapper.run(args);
            if (!(at instanceof Integer n)) {
                return args.stream().anyMatch(CommandRules::mentionsTmp);
            }
            int cut = Math.min(n, args.size());
            return args.subList(0, cut).stream().anyMatch(CommandRules::mentionsTmp) || wordsNameTmp(args.subList(cut, args.size()));
        }
        if (READ_ONLY_COMMANDS.containsKey(name) || RUNS_NO_FILE.contains(name) || (name.equals("tee") && PLACE.get() != null)) {
            return false;
        }
        List<ShellWord> read = new ArrayList<>();
        if (POSIX_SHELLS.contains(name)) {
            Integer codeAt = shellCodeAt(args);
            read.add(get(args, codeAt == null ? -1 : codeAt));
        } else if (name.equals("curl")) {
            Scan s = scan(args, CURL_VALUE, CURL_LONG_VALUE);
            List<String> keys = new ArrayList<>();
            for (String c : codePoints(CURL_WRITES)) {
                keys.add("-" + c);
            }
            for (String l : CURL_WRITES_LONG) {
                keys.add("--" + l);
            }
            for (String key : keys) {
                read.addAll(s.values.getOrDefault(key, List.of()));
            }
        } else if (name.equals("ansible")) {
            Scan s = scan(args, ANSIBLE_VALUE, ANSIBLE_LONG_VALUE);
            ShellWord a = or(s.value.get("-a"), s.value.get("--args"));
            ShellWord m = or(s.value.get("-m"), s.value.get("--module-name"));
            String mod = m == null ? "command" : ANSIBLE_PREFIX.matcher(m.text).replaceFirst("");
            if (a != null && List.of("command", "shell", "raw").contains(mod)) {
                // 모듈이 명령을 실행하는 디렉토리는 그것이 받는 명령줄의 일부가 아니다.
                String code = jsTrim(or(literalJinja(a.text), a.text));
                StringBuilder lead = new StringBuilder();
                Matcher fm = ANSIBLE_FREE_FORM.matcher(code);
                while (fm.find()) {
                    lead.append(fm.group());
                    code = code.substring(fm.end());
                    fm = ANSIBLE_FREE_FORM.matcher(code);
                }
                if (namesTmpPath(lead.toString())) {
                    return true;
                }
                read.add(a);
            }
        }
        // 옵션의 단어에 붙여 쓴 값(-a…, --args=…)은 사본이다: 그 단어는 raw 로 알아본다.
        Predicate<ShellWord> skipped = w -> read.stream().anyMatch(v -> v != null && (v == w || (v.raw.equals(w.raw) && !v.text.equals(w.text))));
        return args.stream().anyMatch(a -> !skipped.test(a) && mentionsTmp(a));
    }

    static List<VerdictReason> internalReasonsAt(String command, int depth, boolean tmp) {
        ShellRead read = readShell(command);
        if (!read.ok()) {
            return read.reasons();
        }
        return placed(linePlace(PLACE.get(), read), () -> readReasons(read, depth, tmp));
    }

    private static List<VerdictReason> readReasons(ShellRead read, int depth, boolean tmp) {
        boolean inTmp = tmp || read.commands().stream().anyMatch(CommandRules::namesTmp);
        List<VerdictReason> out = new ArrayList<>();
        for (SimpleCommand c : read.commands()) {
            Place here = PLACE.get();
            out.addAll(placed(here == null ? null : here.reading(readStdin(c)),
                    () -> concat(redirectReasons(c), wordsReasons(c.words, depth, inTmp, stdinIsReadBody(c)), heredocReasons(c, depth, inTmp))));
        }
        // 명령 치환의 코드는 먼저, 같은 디렉토리에서 돈다: 한 겹 깊게 제 줄로 판정한다.
        for (String code : read.substitutions()) {
            for (VerdictReason r : internalReasonsAt(code, depth + 1, inTmp)) {
                out.add(r.withWhy("명령 치환 안의 명령: " + r.why()));
            }
        }
        return oncePerPart(out);
    }

    /**
     * 사내 박스 명령의 묻는 목록 이유: 그것이 실행하는 어떤 명령 — 파이프라인·목록·반복문·묶음의 각 명령, 그리고 wrapper({@code timeout},
     * {@code env}, {@code nohup})나 {@code ansible -m shell} 이 실행하는 명령 — 도 묻는 목록에 없고, 올려도 물을 자리에 파일을 쓰지 않으면 없다.
     * 규칙이 읽지 못하는 것은 묻는다. /tmp 를 가리키거나 그 아래에서 도는 줄은 그 안의 읽기 전용 목록 밖 명령을 모두 묻는다.
     */
    static List<VerdictReason> internalReasons(String command, String cwd) {
        Place start = cwd == null || rootOf(cwd) == 0 ? null : new Place(cwd, List.of(cwd), false, Set.of(), List.of(), null);
        return readingBoxLine(command, () -> placed(start, () -> internalReasonsAt(command, 0, cwd != null && namesTmpPath(cwd))));
    }

    // ---------------------------------------------------------------- 읽기로 된 줄

    /**
     * 줄이 두고 다시 읽을 수 있는 이름: 어떤 프로그램도 셸도 뜻을 두지 않는 것({@code path} 따위는 zsh 의 PATH 다).
     *
     * <p>⚠ 허용 목록이다: IFS, HOME, PATH, PAGER, GIT_* 는 줄의 나머지가 무엇을 실행하는지나 어떻게 읽히는지를 바꾼다.
     */
    private static final Pattern LINE_NAME =
            Pattern.compile("^(?!.*path\\z)([a-z_][a-z0-9_]*|[A-Z][A-Z0-9]?|DIR|FILE|LOG|BASE|ROOT|APP|SRC)\\z");
    private static final Pattern SECRET_VARIABLE = Pattern.compile("pass|pwd|secret|token|key|cred|auth", Pattern.CASE_INSENSITIVE);
    /** 줄의 맨 앞에 있어 언제나 나머지와 같은 셸에서 도는 할당, 값은 셸이 쓴 그대로 두는 것. */
    private static final Pattern LEADING_ASSIGNMENT = Pattern.compile("^[ \\t\\n]*([A-Za-z_][A-Za-z0-9_]*)="
            + "([A-Za-z0-9_./~:@%+,-]+|'[A-Za-z0-9_./:@%+,-]+'|\"[A-Za-z0-9_./:@%+,-]+\")[ \\t]*(?:;(?!;)|&&|\\n)");
    private static final Pattern PLAIN_VARIABLE = Pattern.compile("\\$(?:\\{([A-Za-z_][A-Za-z0-9_]*)\\}|([A-Za-z_][A-Za-z0-9_]*))");
    private static final Pattern QUOTE_OR_BACKSLASH = Pattern.compile("['\\\\]");
    private static final Pattern FROM_EQUALS = Pattern.compile("=.*\\z", Pattern.DOTALL);
    private static final Pattern FROM_PLUS_EQUALS = Pattern.compile("\\+?=.*\\z", Pattern.DOTALL);

    private static final String VARIABLE_WHY = "이 줄에서 정하지 않은 변수를 읽어요 — 서버의 환경 변수에는 비밀값이 있을 수 있어요.";
    private static final String TEST_WHY = "이 조건식은 인자를 계산식으로 읽어요 — 그 안의 명령이 실행될 수 있어요.";
    private static final String XARGS_WHY = "xargs 는 받은 이름을 인자로 붙여요 — 옵션을 따지는 명령이면 이름이 옵션이 될 수 있어요.";
    private static final String LOOP_WHY = "이 반복문은 규칙이 읽지 않아요 — 이름과 도는 값이 그대로 적힌 것만 읽어요.";
    private static final String INPUT_WHY = "입력을 셸이 정하는 파일이나 장치에서 받아요 — 다른 곳으로 접속할 수 있어요.";

    private static VerdictReason unlisted(String part, String name) {
        return base(part, name + " 는 서버가 묻지 않고 실행하는 읽기 전용 명령 목록에 없어요.").orKind(AskKind.UNLISTED);
    }

    /** 줄이 그 변수들에 주는 것: 두는 이름과, 쓴 그대로 아는 값. */
    record LineVars(Set<String> names, Map<String, String> values) {
    }

    private static final LineVars NO_VARS = new LineVars(Set.of(), Map.of("HOME", "~"));
    private static final List<String> LINE_RESERVED = List.of("!", "if", "then", "else", "elif", "do", "while");

    private static List<ShellWord> withoutReserved(List<ShellWord> words) {
        int k = 0;
        while (k < words.size() && LINE_RESERVED.contains(words.get(k).raw)) {
            k++;
        }
        return words.subList(k, words.size());
    }

    private static boolean rawAt(List<ShellWord> ws, int i, String raw) {
        return i < ws.size() && ws.get(i).raw.equals(raw);
    }

    /** 단순 명령 하나가 줄의 나머지에 두는 이름들. */
    private static List<String> namesSet(SimpleCommand c) {
        List<ShellWord> ws = withoutReserved(c.words);
        if (rawAt(ws, 0, "for")) {
            return ws.size() > 1 ? List.of(ws.get(1).raw) : List.of();
        }
        int read = rawAt(ws, 0, "IFS=") ? 1 : 0;
        if (rawAt(ws, read, "read")) {
            return ws.stream().skip(read + 1L).map(w -> w.raw).toList();
        }
        return ws.stream().allMatch(w -> test(ASSIGNMENT, w.raw))
                ? ws.stream().map(w -> FROM_PLUS_EQUALS.matcher(w.raw).replaceFirst("")).toList() : List.of();
    }

    private static LineVars lineVars(String command, List<SimpleCommand> commands, LineVars outer) {
        List<String> set = commands.stream().flatMap(c -> namesSet(c).stream()).toList();
        Map<String, String> values = new HashMap<>(outer.values());
        set.forEach(values::remove);
        Matcher m = LEADING_ASSIGNMENT.matcher(command);
        for (int from = 0; m.region(from, command.length()).find(); from = m.end()) {
            String name = m.group(1);
            if (test(LINE_NAME, name) && Collections.frequency(set, name) == 1) {
                values.put(name, m.group(2).replaceAll("['\"]", ""));
            }
        }
        Set<String> names = new HashSet<>(outer.names());
        set.stream().filter(n -> test(LINE_NAME, n) && !test(SECRET_VARIABLE, n)).forEach(names::add);
        return new LineVars(names, values);
    }

    /** 값을 아는 변수를 값으로 쓴 단어 — 하나라도 모르거나 따옴표가 가릴 수 있으면 있던 그대로. */
    private static ShellWord known(ShellWord w, LineVars vars) {
        if (!w.dollar || w.vars.isEmpty() || test(QUOTE_OR_BACKSLASH, w.raw)) {
            return w;
        }
        Matcher m = PLAIN_VARIABLE.matcher(w.text);
        StringBuilder text = new StringBuilder();
        while (m.find()) {
            String v = vars.values().get(or(m.group(1), m.group(2)));
            if (v == null) {
                return w;
            }
            m.appendReplacement(text, Matcher.quoteReplacement(v));
        }
        m.appendTail(text);
        if (text.indexOf("$") >= 0) {
            return w;
        }
        ShellWord out = new ShellWord();
        out.text = text.toString();
        out.raw = w.raw;
        out.glob = w.glob;
        out.brace = w.brace;
        return out;
    }

    private static List<VerdictReason> variableReasons(List<ShellWord> words, LineVars vars) {
        return words.stream()
                .filter(w -> w.vars.stream().anyMatch(v -> !vars.names().contains(v) && !vars.values().containsKey(v)))
                .map(w -> base(w.raw, VARIABLE_WHY).orKind(AskKind.EXPANSION)).toList();
    }

    private static boolean shellDecides(ShellWord w) {
        return w.dollar || w.open || w.glob || w.brace;
    }

    private static final Set<String> BY_PLACE = Set.of("uniq", "date", "hostname", "openssl", "ssh-keygen");
    private static final Set<String> TAKES_PROGRAM = Set.of("sed", "awk", "gawk", "mawk", "nawk", "jq");
    private static final Pattern SED_VALUED = Pattern.compile("^-[nrEsuz]*l\\z|^--l[a-z-]*\\z");
    private static final Pattern AWK_VALUED = Pattern.compile("^-[A-Za-z]*[vFeWZ]\\z|^--(a|fi|so)[a-z-]*\\z");
    private static final Pattern JQ_VALUED = Pattern.compile("^-[A-Za-z]*L\\z|^--(indent|library-path)\\z");
    private static final Pattern JQ_TWO_VALUED = Pattern.compile("^--(arg|argjson|slurpfile|rawfile)\\z");
    private static final Pattern SED_SCRIPT_OPTION = Pattern.compile("^-[nrEsuz]*e|^--e");
    private static final Pattern SED_SCRIPT_NEXT = Pattern.compile("^(-[nrEsuz]*e|--e[a-z]*)\\z");
    private static final Pattern MAY_BE_OPTION = Pattern.compile("^[-*?\\[\\]]");
    private static final Pattern GLOB_END = Pattern.compile("[^*?\\[\\]]*\\z");

    /** {@link #TAKES_PROGRAM} 의 명령에서 프로그램이 {@code args[i]} 앞에 적혀 있는가. 옵션의 값은 프로그램이 아니다. */
    private static boolean programBefore(String name, List<ShellWord> args, int i) {
        Pattern valued = name.equals("sed") ? SED_VALUED : name.equals("jq") ? JQ_VALUED : AWK_VALUED;
        for (int j = 0; j < i; j++) {
            ShellWord w = args.get(j);
            if (name.equals("sed") && test(SED_SCRIPT_OPTION, w.text)) {
                return j + 1 < i || !test(SED_SCRIPT_NEXT, w.text);
            }
            if (name.equals("jq") && test(JQ_TWO_VALUED, w.text)) {
                j += 2;
            } else if (test(valued, w.text)) {
                j++;
            } else if (!w.text.startsWith("-") && !w.glob) {
                return true;
            }
        }
        return false;
    }

    /**
     * 따옴표 없는 와일드카드가 펼쳐진 이름이 그 명령의 옵션이 될 수 없는가: 단어가 시작한 대로 시작하거나, — action 이 온 단어인 find 는 —
     * 어느 action 과도 다르게 끝난다. {@link #BY_PLACE} 의 명령은 단어의 자리만으로 정해진다.
     */
    private static boolean globKeepsPlace(String name, List<ShellWord> args, int i) {
        ShellWord a = args.get(i);
        if (BY_PLACE.contains(name)) {
            return false;
        }
        if (TAKES_PROGRAM.contains(name) && !programBefore(name, args, i)) {
            return false;
        }
        if (!test(MAY_BE_OPTION, a.text)) {
            return true;
        }
        Matcher m = GLOB_END.matcher(a.text);
        String end = m.find() ? m.group() : "";
        return name.equals("find") && !end.isEmpty() && FIND_ACTIONS.stream().noneMatch(f -> f.endsWith(end));
    }

    private static final Pattern FILE_OPTION = Pattern.compile("^-[lv]*f\\z");
    private static final Pattern QUOTED_VARIABLE = Pattern.compile("^\"\\$[^\"$`\\\\]*\"\\z");

    /** openssl 의 {@code -in} 이나 ssh-keygen 의 {@code -f} 가 여는 파일로 쓴, 따옴표 안의 변수: 무엇이 들었든 한 단어이고 옵션이 되지 않는다. */
    private static boolean isFileValue(String name, List<ShellWord> args, int i) {
        String option = i > 0 ? args.get(i - 1).text : "";
        ShellWord w = args.get(i);
        return (name.equals("openssl") ? option.equals("-in") : name.equals("ssh-keygen") && test(FILE_OPTION, option))
                && !w.vars.isEmpty() && test(QUOTED_VARIABLE, w.raw);
    }

    private static final String S_CLIENT_INPUT_WHY =
            "openssl s_client 는 받은 입력을 상대 서비스에 보내요 — 앞에 빈 echo 를 잇거나 </dev/null 을 줄 때만 바로 실행해요.";
    private static final Pattern STDIN_FILE = Pattern.compile("^0?<\\z");

    /** s_client 는 읽은 것을 서비스에 보낸다: 받는 것이 없을 때만 묻지 않는다. */
    private static List<VerdictReason> sentInputReasons(SimpleCommand c) {
        if (IntStream.range(1, c.words.size())
                .noneMatch(i -> c.words.get(i).text.equals("s_client") && c.words.get(i - 1).text.equals("openssl"))) {
            return List.of();
        }
        Redirect input = last(c.redirects.stream().filter(rd -> test(STDIN_REDIRECT, rd.op)).toList());
        boolean nothing = input != null
                ? test(STDIN_FILE, input.op) && input.target != null && input.target.raw.equals("/dev/null")
                : c.fedBy != null && c.fedBy.words.size() == 1 && c.fedBy.words.get(0).raw.equals("echo");
        return nothing ? List.of() : List.of(base("s_client", S_CLIENT_INPUT_WHY).orKind(AskKind.READ_OPTION));
    }

    /** 목록의 읽기 전용 명령이 그 인자에 대해 주는 이유. */
    private static List<VerdictReason> argumentReasons(String name, CommandRule rule, List<ShellWord> args) {
        if (!rule.constrained()) {
            return List.of();
        }
        List<ShellWord> words = name.equals("find") ? withoutReadingExec(args) : args;
        List<VerdictReason> out = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            ShellWord a = words.get(i);
            if (isFileValue(name, words, i)) {
                continue;
            }
            if (a.dollar || a.open || a.brace) {
                out.add(base(a.raw, EXPANDS_WHY).orKind(AskKind.EXPANSION));
            } else if (a.glob && !globKeepsPlace(name, words, i)) {
                out.add(base(a.raw, GLOB_WHY).orKind(AskKind.EXPANSION));
            }
        }
        out.addAll(kinded(AskKind.READ_OPTION, rule.check().check(words)));
        return out;
    }

    private static boolean readsWhateverItIsGiven(ShellWord w) {
        CommandRule rule = w == null || shellDecides(w) ? null : READ_ONLY_COMMANDS.get(w.text);
        return rule != null && !rule.constrained();
    }

    /** 어떤 인자로도 쓰지 못하는 목록의 명령을 실행하는 {@code -exec} 를 하나씩 뺀 find 의 단어들; 그 밖의 것은 남아 묻는다. */
    private static List<ShellWord> withoutReadingExec(List<ShellWord> args) {
        List<ShellWord> out = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            String w = args.get(i).text;
            if ((w.equals("-exec") || w.equals("-execdir")) && readsWhateverItIsGiven(get(args, i + 1))) {
                int end = i + 2;
                while (end < args.size() && !args.get(end).text.equals(";")
                        && !(args.get(end).text.equals("+") && args.get(end - 1).text.equals("{}"))) {
                    end++;
                }
                if (end < args.size() && args.subList(i, end).stream().noneMatch(CommandRules::shellDecides)) {
                    i = end;
                    continue;
                }
            }
            out.add(args.get(i));
        }
        return out;
    }

    private static final Pattern SET_OPTION =
            Pattern.compile("^([-+][eux]+|[-+][eux]*o|pipefail|errexit|nounset|xtrace)\\z");
    private static final Pattern NUMBER_TEST = Pattern.compile("^-(eq|ne|lt|le|gt|ge)\\z");
    private static final Pattern PRINTF_COUNT = Pattern.compile("%[^%A-Za-z]*[hjlLtz]*n");
    private static final Set<String> TEST_OPERATORS =
            Set.of("=", "==", "!=", "<", ">", "-eq", "-ne", "-lt", "-le", "-gt", "-ge", "-nt", "-ot", "-ef", "-a", "-o", ")");
    private static final Pattern STATUS_VARIABLE = Pattern.compile("^\"?\\$[?#$!]\"?\\z");
    private static final Pattern ALL_POSITIONALS = Pattern.compile("\\$\\{?@");
    private static final Pattern QUOTED_PARTS = Pattern.compile("\\\\.|'[^']*'|\"(?:[^\"\\\\]|\\\\.)*\"", Pattern.DOTALL);
    private static final Pattern XARGS_FLAG = Pattern.compile("^-([0rt]+|[nPL][0-9]+|d.+|I(\\{\\}|%))\\z"
            + "|^--(null|no-run-if-empty|(max-args|max-procs|max-lines)=[0-9]+)\\z");
    private static final Pattern XARGS_VALUED = Pattern.compile("^-[nPLd]\\z");

    private static List<VerdictReason> decidedReasons(List<ShellWord> words) {
        return words.stream().filter(CommandRules::shellDecides).map(a -> base(a.raw, EXPANDS_WHY).orKind(AskKind.EXPANSION)).toList();
    }

    /** {@code test} · {@code [} 의 단어가, 뒤 단어를 계산식으로 읽는 {@code -v} 가 될 수 있는가. */
    private static boolean mayBecomeTestOption(List<ShellWord> args, int i) {
        ShellWord w = args.get(i);
        if (test(STATUS_VARIABLE, w.raw)) {
            return false;
        }
        if (w.brace || (w.glob && test(MAY_BE_OPTION, w.text))) {
            return true;
        }
        if (!w.dollar) {
            return false;
        }
        // 큰따옴표 밖이거나 "$@" 이면 옵션과 그 피연산자, 여러 단어가 될 수 있다.
        if (test(ALL_POSITIONALS, w.raw) || QUOTED_PARTS.matcher(w.raw).replaceAll("").contains("$")) {
            return true;
        }
        ShellWord next = i + 1 < args.size() ? args.get(i + 1) : null;
        return next != null && (shellDecides(next) || !TEST_OPERATORS.contains(next.text));
    }

    /**
     * 줄을 잇기만 하는 것 — 조건, 쉼, 다른 명령에 거는 한도 — 스스로는 아무것도 읽거나 바꾸지 않는다. 그런 이름이 아니면 null.
     */
    private static List<VerdictReason> glueReasons(String name, List<ShellWord> args, LineVars vars, int depth) {
        switch (name) {
            case "true", "false", "sleep":
                return List.of();
            case "set":
                return args.stream().filter(a -> shellDecides(a) || !test(SET_OPTION, a.text)).map(a -> unlisted(a.raw, "set")).toList();
            case "[", "[[", "test": {
                int last = args.size() - 1;
                List<ShellWord> words = name.equals("[") && last >= 0 && args.get(last).text.equals("]") ? args.subList(0, last) : args;
                // -v 와 [[ 의 수 비교는 계산식이고, 그 배열 첨자는 명령 치환을 실행한다.
                List<VerdictReason> out = new ArrayList<>();
                for (int i = 0; i < words.size(); i++) {
                    ShellWord a = words.get(i);
                    if (a.text.equals("-v") || a.text.equals("-R")
                            || (name.equals("[[") ? a.dollar || test(NUMBER_TEST, a.text) : mayBecomeTestOption(words, i))) {
                        out.add(base(a.raw, TEST_WHY).orKind(AskKind.EXPANSION));
                    }
                }
                return out;
            }
            case "printf": {
                int format = !args.isEmpty() && args.get(0).text.equals("--") ? 1 : 0;
                // -v 와 %n 은, n 앞에 길이가 붙어도, 변수를 둔다.
                List<VerdictReason> out = new ArrayList<>();
                for (int i = 0; i < args.size(); i++) {
                    ShellWord a = args.get(i);
                    if (a.text.startsWith("-v") || (i <= format && shellDecides(a)) || (i == format && test(PRINTF_COUNT, a.text))) {
                        out.add(unlisted(a.raw, "printf"));
                    }
                }
                return out;
            }
            case "timeout": {
                Integer at = (Integer) WRAPPERS.get("timeout").run(args);
                return at == null ? List.of()
                        : concat(decidedReasons(args.subList(0, at)), lineReasons(args.subList(at, args.size()), vars, depth + 1));
            }
            case "xargs": {
                int i = 0;
                while (i < args.size() && args.get(i).text.startsWith("-")) {
                    String w = args.get(i).text;
                    if (test(XARGS_FLAG, w)) {
                        i++;
                    } else if (test(XARGS_VALUED, w)
                            || (w.equals("-I") && i + 1 < args.size() && List.of("{}", "%").contains(args.get(i + 1).text))) {
                        i += 2;
                    } else {
                        return List.of(base(args.get(i).raw, XARGS_WHY).orKind(AskKind.WRAPPER));
                    }
                }
                List<VerdictReason> decided = decidedReasons(args.subList(0, Math.min(i, args.size())));
                ShellWord run = get(args, i);
                if (run == null || readsWhateverItIsGiven(run)) {
                    return decided;
                }
                return concat(decided, List.of(READ_ONLY_COMMANDS.containsKey(run.text)
                        ? base(run.raw, XARGS_WHY).orKind(AskKind.WRAPPER) : unlisted(run.raw, run.text)));
            }
            default:
                return null;
        }
    }

    /** 단순 명령 하나의 단어들에 대한 이유 — 목록의 읽기이거나 그 둘레로 줄을 이루는 것이면 없다. */
    private static List<VerdictReason> lineReasons(List<ShellWord> words, LineVars vars, int depth) {
        if (depth > MAX_DEPTH) {
            return List.of(base(words.isEmpty() ? "" : words.get(0).raw, DEEP_WHY).orKind(AskKind.WRAPPER));
        }
        List<ShellWord> ws = withoutReserved(words);
        if (ws.isEmpty() || (ws.size() == 1 && List.of("fi", "done").contains(ws.get(0).raw))) {
            return List.of();
        }
        // read 가 받는 것을 도는 반복문만 저절로 끝난다.
        if (words.subList(0, words.size() - ws.size()).stream().anyMatch(w -> w.raw.equals("while"))) {
            int from = rawAt(ws, 0, "IFS=") ? 1 : 0;
            List<ShellWord> names = ws.stream().skip(from + 1L).filter(w -> !w.raw.equals("-r")).toList();
            return rawAt(ws, from, "read") && !names.isEmpty() && names.stream().allMatch(w -> test(LINE_NAME, w.raw))
                    ? List.of() : List.of(base("while", LOOP_WHY).orKind(AskKind.SYNTAX));
        }
        if (rawAt(ws, 0, "for")) {
            if (ws.size() < 4 || !test(LINE_NAME, ws.get(1).raw) || !rawAt(ws, 2, "in")) {
                return List.of(base("for", LOOP_WHY).orKind(AskKind.SYNTAX));
            }
            return variableReasons(ws.subList(3, ws.size()), vars);
        }
        int k = 0;
        while (k < ws.size() && test(ASSIGNMENT, ws.get(k).raw)) {
            k++;
        }
        boolean stays = k == ws.size();
        ShellWord changes = ws.subList(0, k).stream()
                .filter(w -> firstChanging(List.of(w)) != null
                        && !(stays && test(LINE_NAME, FROM_EQUALS.matcher(w.raw).replaceFirst(""))))
                .findFirst().orElse(null);
        if (changes != null) {
            return List.of(base(changes.raw, ENV_PREFIX_WHY).orKind(AskKind.ENV_PREFIX));
        }
        if (stays) {
            return variableReasons(ws, vars);
        }
        ShellWord first = ws.get(k);
        List<ShellWord> args = ws.stream().skip(k + 1L).map(w -> known(w, vars)).toList();
        boolean bracket = first.raw.equals("[") || first.raw.equals("[[");
        if (!bracket && shellDecides(first)) {
            return List.of(base(first.raw, NAME_EXPANDS_WHY).orKind(AskKind.EXPANSION));
        }
        String name = first.text;
        if (name.equals("sudo")) {
            return List.of(base("sudo", "관리자 권한(sudo)으로 실행하는 명령이에요.").orKind(AskKind.PRIVILEGE));
        }
        List<VerdictReason> unknown = variableReasons(args, vars);
        List<VerdictReason> glue = glueReasons(name, args, vars, depth);
        if (glue != null) {
            return concat(unknown, glue);
        }
        CommandRule rule = or(READ_ONLY_COMMANDS.get(name), SHOWS_IN_PART.get(name));
        return rule == null ? List.of(unlisted(name, name)) : concat(unknown, argumentReasons(name, rule, args));
    }

    private static final Pattern DESCRIPTOR = Pattern.compile("^[0-9-]\\z");
    private static final Pattern NETWORK_DEVICE = Pattern.compile("(^|/)(dev|tcp|udp)/");

    /** 명령의 리다이렉션이 읽기 이상으로 하는 것: 다른 descriptor 로 잇기, 버리기, 파일 읽기면 없다. */
    private static List<VerdictReason> lineRedirectReasons(SimpleCommand c, LineVars vars) {
        List<VerdictReason> out = new ArrayList<>();
        for (Redirect rd : c.redirects) {
            String op = LEADING_DIGITS.matcher(rd.op).replaceFirst("");
            ShellWord t = rd.target;
            if (t == null) {
                out.add(base(rd.op, WRITE_REDIRECT_WHY).orKind(AskKind.REDIRECT));
            } else if (op.equals("<<") || op.equals("<<-")) {
                ShellWord taker = heredocTaker(c);
                if (rd.body == null) {
                    out.add(base("<<", HEREDOC_EXPANDS_WHY).orKind(AskKind.HEREDOC));
                } else if (taker == null || !HEREDOC_READERS.contains(taker.text)) {
                    out.add(base(taker == null ? "<<" : taker.raw, heredocToWhy(taker == null ? "" : taker.text)).orKind(AskKind.HEREDOC));
                }
            } else if (op.equals("<<<")) {
                out.addAll(variableReasons(List.of(t), vars));
            } else if ((op.equals(">&") || op.equals("<&")) && test(DESCRIPTOR, t.raw)) {
                continue;
            } else if (t.raw.equals("/dev/null") && !op.equals("<>")) {
                continue;
            } else if (op.equals("<")) {
                // bash 는 /dev/tcp 아래의 경로로 접속을 연다.
                if (shellDecides(t) || test(NETWORK_DEVICE, t.text)) {
                    out.add(base(t.raw, INPUT_WHY).orKind(AskKind.REDIRECT));
                }
            } else {
                out.add(base(rd.op, WRITE_REDIRECT_WHY).orKind(AskKind.REDIRECT));
            }
        }
        return out;
    }

    /**
     * 명령줄의 읽기 전용 목록 이유 — 그것이 실행하는 모든 명령(파이프라인·묶음·반복문·조건·명령 치환의)이 목록의 읽기 전용 명령이고 파일을 쓰지
     * 않으면 없다. 하는 일이나 읽을 수 없는 것 때문에 묻고, 쓴 모양 때문에 묻지 않는다.
     */
    static List<VerdictReason> listReasons(String command) {
        return listReasons(command, 0, NO_VARS);
    }

    private static List<VerdictReason> listReasons(String command, int depth, LineVars outer) {
        if (depth > MAX_DEPTH) {
            return List.of(base("$(", DEEP_WHY).orKind(AskKind.WRAPPER));
        }
        ShellRead read = readShell(command);
        if (!read.ok()) {
            return read.reasons();
        }
        if (read.commands().isEmpty() && read.substitutions().isEmpty()) {
            return List.of(base("", "명령이 비어 있어요.").orKind(AskKind.SYNTAX));
        }
        LineVars vars = lineVars(command, read.commands(), outer);
        List<VerdictReason> out = new ArrayList<>();
        if (read.background()) {
            out.add(base("&", BACKGROUND_WHY).orKind(AskKind.SYNTAX));
        }
        for (SimpleCommand c : read.commands()) {
            out.addAll(lineRedirectReasons(c, vars));
            out.addAll(sentInputReasons(c));
            out.addAll(lineReasons(c.words, vars, depth));
        }
        for (String code : read.substitutions()) {
            for (VerdictReason r : listReasons(code, depth + 1, vars)) {
                out.add(r.withWhy("명령 치환 안의 명령: " + r.why()));
            }
        }
        return oncePerPart(out);
    }

    // ---------------------------------------------------------------- sudo

    /** 글자로만 보는 sudo: 앞이 줄의 처음·빈칸·구분자이고 뒤가 빈칸이나 끝이다. 데이터 속의 것이어도 묻는다. */
    private static final Pattern SUDO_WORD = Pattern.compile("(^|[" + WS_CHARS + ";&|(`])sudo([" + WS_CHARS + "]|\\z)");
    /** 규칙이 읽지 못한 코드에서 보는 sudo: 따옴표나 경로 뒤의 것까지. */
    private static final Pattern SUDO_UNREAD = Pattern.compile("(^|[^A-Za-z0-9_.-])sudo(?![A-Za-z0-9_.-])");

    /**
     * 줄이 sudo 를 실행하는가(RD-I3b) — 그런 명령은 늘 묻고 기억하지 않는다. 경로로 쓴 것, 따옴표 안의 것, 다른 명령이 받아 실행할 수 있는 코드
     * ({@code bash -c}, {@code eval}, {@code ansible -a}, here-document)까지 본다. 규칙이 읽지 못하는 코드는 글자로 본다.
     */
    public static boolean runsSudo(String command) {
        return runsSudo(command, 0);
    }

    private static boolean runsSudo(String code, int depth) {
        if (test(SUDO_WORD, code)) {
            return true;
        }
        ShellRead read = depth > MAX_DEPTH ? null : readShell(code);
        if (read == null || !read.ok()) {
            return test(SUDO_UNREAD, code);
        }
        return read.substitutions().stream().anyMatch(s -> runsSudo(s, depth + 1))
                || read.commands().stream().anyMatch(c -> wordsRunSudo(c.words, depth) || inputRunsSudo(c, code, depth));
    }

    private static boolean wordsRunSudo(List<ShellWord> words, int depth) {
        if (depth > MAX_DEPTH) {
            return words.stream().anyMatch(w -> test(SUDO_UNREAD, w.text));
        }
        List<ShellWord> ws = withoutReservedLeading(words);
        while (!ws.isEmpty() && test(ASSIGNMENT, ws.get(0).raw)) {
            ws = ws.subList(1, ws.size());
        }
        if (ws.isEmpty()) {
            return false;
        }
        String name = fileName(ws.get(0).text);
        List<ShellWord> args = ws.subList(1, ws.size());
        if (name.equals("sudo")) {
            return true;
        }
        Wrapper wrapper = WRAPPERS.get(name);
        Object at = wrapper != null ? wrapper.run(args)
                : name.equals("xargs") ? (Object) skipOptions(args, XARGS_TAKES_VALUE) : null;
        if (at instanceof Integer n) {
            return wordsRunSudo(from(args, n), depth + 1);
        }
        // wrapper 가 이유로 답하면 무엇을 실행하는지 규칙이 읽지 않은 것이라, 받은 단어를 모두 본다.
        if ((wrapper != null && at == null) || runsNothingGiven(name, args)) {
            return false;
        }
        return args.stream().anyMatch(a -> runsSudo(a.text, depth + 1)
                || (a.text.startsWith("--") && a.text.contains("=") && runsSudo(a.text.substring(a.text.indexOf('=') + 1), depth + 1)));
    }

    /** 명령이 표준 입력으로 받는 것 — here-document, here-string, 파이프로 이은 echo — 이 코드라면 sudo 를 실행하는가. */
    private static boolean inputRunsSudo(SimpleCommand c, String code, int depth) {
        List<ShellWord> ws = ranWords(c.words);
        String name = ws.isEmpty() ? "" : fileName(ws.get(0).text);
        if (HEREDOC_READERS.contains(name) || (!ws.isEmpty() && runsNothingGiven(name, ws.subList(1, ws.size())))) {
            return false;
        }
        for (Redirect rd : c.redirects) {
            if (test(HEREDOC_OP, rd.op) && (rd.body == null ? test(SUDO_UNREAD, code) : runsSudo(rd.body, depth + 1))) {
                return true;
            }
            if (rd.op.endsWith("<<<") && rd.target != null && runsSudo(rd.target.text, depth + 1)) {
                return true;
            }
        }
        String fed = c.fedBy == null ? null : printed(c.fedBy);
        return fed != null && runsSudo(fed, depth + 1);
    }

    /** 받은 단어나 입력을 실행하지 않는 명령인가: 이름만으로, 또는 목록의 읽기로 쓰여서. */
    private static boolean runsNothingGiven(String name, List<ShellWord> args) {
        CommandRule rule = or(READ_ONLY_COMMANDS.get(name), SHOWS_IN_PART.get(name));
        return RUNS_NO_FILE.contains(name) || GIVEN_NO_CODE.contains(name) || (rule != null && rule.check().check(args).isEmpty());
    }

    // ---------------------------------------------------------------- 판정

    static List<VerdictReason> alwaysAskReasons(String text, List<String> patterns) {
        List<VerdictReason> out = new ArrayList<>();
        for (String p : new LinkedHashSet<>(patterns)) {
            if (p != null && !p.isEmpty() && text.contains(p)) {
                out.add(new VerdictReason(p, "이 서버의 관리자가 '항상 승인받기'로 정한 내용(" + p + ")이 들어 있어요.", VerdictReason.Source.ALWAYS_ASK));
            }
        }
        return out;
    }

    /**
     * 명령줄 하나를 판정한다. 차례로: 그 안의 항상 승인받기 패턴은 무엇이 어떻든 묻는다; 목록의 읽기 전용 명령만 실행하는 줄은 돈다
     * ({@code read-only}); 사내 박스에서 묻는 목록에 든 것이 없는 명령은 돈다({@code internal}); 이 문자열 그대로의 기억한 승인은 돈다
     * ({@code remembered}); 나머지는 묻는다.
     */
    public static CommandJudgement judgeCommand(String command, Options opts) {
        List<VerdictReason> always = alwaysAskReasons(command, opts.alwaysAsk());
        List<VerdictReason> listed = listReasons(command);
        boolean internal = opts.kind() == RuleKind.FLEET && !listed.isEmpty();
        List<VerdictReason> reasons;
        List<String> outer = TRUSTED_ORGS.get();
        // 한 호스트와 한 owner 가 아닌 값은 아무것도 믿지 않는다: 실수이거나 식에 숨겨 넣은 패턴일 수밖에 없다.
        TRUSTED_ORGS.set(opts.trustedGitOrgs().stream().filter(org -> org != null && GIT_ORG.matcher(org).find()).toList());
        try {
            reasons = internal ? internalReasons(command, opts.cwd()) : listed;
        } finally {
            TRUSTED_ORGS.set(outer);
        }
        if (!always.isEmpty()) {
            return CommandJudgement.ask(concat(always, reasons));
        }
        if (reasons.isEmpty()) {
            return CommandJudgement.auto(internal ? AutoBecause.INTERNAL : AutoBecause.READ_ONLY);
        }
        if (opts.remembered()) {
            return CommandJudgement.auto(AutoBecause.REMEMBERED);
        }
        return CommandJudgement.ask(reasons);
    }

    // 숨은 이름은 로그인 셸·ssh·systemd 사용자 unit·git hook 과 도구들의 설정·열쇠가 있는 자리다; 그냥 두는 것은 박스의 어떤
    // 프로그램도 스스로 읽지 않는 것이다.
    private static final Pattern HARMLESS_HIDDEN = Pattern.compile("\\.(github|gitignore|dockerignore|editorconfig)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SYSTEM_DIR = Pattern.compile(
            "/(etc|usr|bin|sbin|lib|lib32|lib64|boot|dev|proc|sys|run|var/(spool|run))(/[\\s\\S]*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOME_BIN = Pattern.compile("(~|/root|/home/[^/]+)/bin(/[\\s\\S]*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern SECRET_NAME = Pattern.compile("([^/]*[._-])?(secrets?|credentials?|passwords?|passwd|shadow)"
            + "(\\.(json|ya?ml|env|txt|ini|conf|cfg|properties|toml|enc|age|gpg))*|id_(rsa|dsa|ecdsa|ed25519)"
            + "|[^/]*\\.(env|pem|key|p12|pfx|jks|keystore|kdbx)", Pattern.CASE_INSENSITIVE);

    /** 어디에 있든 묻는 파일 — 로그인이나 저절로 실행되는 것을 바꾸거나 비밀값이 든 것. 아니면 null. */
    private static VerdictReason weightyFile(String path) {
        List<String> names = Arrays.stream(path.split("/")).filter(n -> !n.isEmpty() && !n.equals(".") && !n.equals("~")).toList();
        if (names.stream().anyMatch(n -> SECRET_NAME.matcher(n).matches())) {
            return base(path, "비밀값이나 열쇠가 든 파일일 수 있어요 — 있던 파일은 바뀌어요.").orKind(AskKind.PUSH_SECRET);
        }
        if (SYSTEM_DIR.matcher(path).matches() || HOME_BIN.matcher(path).matches()
                || names.stream().anyMatch(n -> n.startsWith(".") && !HARMLESS_HIDDEN.matcher(n).matches())) {
            return base(path, "로그인이나 저절로 실행되는 것을 바꿀 수 있는 자리의 파일이에요 — 있던 파일은 바뀌어요.").orKind(AskKind.PUSH_STARTUP);
        }
        return null;
    }

    /** 적힌 그대로 {@code path} 가 {@code dir} 아래의 파일을 이름하는가. {@code ~} 와 절대 경로가 같은 곳인지는 알 수 없고, {@code /} 는 시작 디렉토리로 치지 않는다. */
    private static boolean writtenInside(String path, String dir) {
        char root = rootOf(dir);
        List<String> d = partsOf(dir);
        List<String> p = partsOf(path);
        if (root == 0 || root != rootOf(path) || d.isEmpty() || path.endsWith("/") || path.endsWith("/.")) {
            return false;
        }
        return !d.contains("..") && !p.contains("..") && p.size() > d.size() && p.subList(0, d.size()).equals(d);
    }

    private static char rootOf(String p) {
        return p.startsWith("/") ? '/' : p.equals("~") || p.startsWith("~/") ? '~' : 0;
    }

    private static List<String> partsOf(String p) {
        return Arrays.stream(p.split("/")).filter(n -> !n.isEmpty() && !n.equals(".")).toList();
    }

    private static List<VerdictReason> writeReasons(String path, RuleKind kind, String dir) {
        if (kind != RuleKind.FLEET || dir == null || !writtenInside(path, dir)) {
            return List.of(base(path, "서버에 파일을 쓰는 호출이에요 — 있던 파일은 바뀌어요.").orKind(AskKind.PUSH));
        }
        VerdictReason weighty = weightyFile(path);
        return weighty == null ? List.of() : List.of(weighty);
    }

    /** 내용을 모르는 파일 호출({@link #judgePath(PathOp, String, List, RuleKind, String, byte[])}). */
    public static CommandJudgement judgePath(PathOp op, String path, List<String> alwaysAsk, RuleKind kind, String dir) {
        return judgePath(op, path, alwaysAsk, kind, dir, null);
    }

    /**
     * 경로로 판정하는 파일 호출: 목록·읽기는 경로에 항상 승인받기 패턴이 없으면 돈다. 쓰기는 사내 박스의 시작 디렉토리 {@code dir} 안이고
     * {@link #weightyFile} 이 아닐 때만 돌고, {@code kind} 나 {@code dir} 이 null 이면 묻는다. 사내 박스에 쓰는 {@code content} 는, 알면,
     * {@link #scriptReasons} 로도 판정한다.
     */
    public static CommandJudgement judgePath(PathOp op, String path, List<String> alwaysAsk, RuleKind kind, String dir, byte[] content) {
        List<VerdictReason> always = alwaysAskReasons(path, alwaysAsk == null ? List.of() : alwaysAsk);
        List<VerdictReason> reasons = op == PathOp.WRITE ? writeReasons(path, kind, dir) : List.of();
        if (op == PathOp.WRITE && kind == RuleKind.FLEET && content != null) {
            reasons = concat(reasons, scriptReasons(path, content, false));
        }
        if (!always.isEmpty()) {
            return CommandJudgement.ask(concat(always, reasons));
        }
        if (reasons.isEmpty()) {
            return CommandJudgement.auto(op == PathOp.WRITE ? AutoBecause.INTERNAL : AutoBecause.READ_ONLY);
        }
        return CommandJudgement.ask(reasons);
    }

    private static List<String> concatStrings(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return List.copyOf(out);
    }

    // ---------------------------------------------------------------- 올리는 스크립트의 내용 (ADR s8kd3v)

    private static final Pattern SCRIPT_NAME = Pattern.compile("\\.(sh|bash|dash|zsh|ksh)\\z", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCRIPT_SHEBANG = Pattern.compile("^#![^\\n]*[/ \\t](sh|bash|dash|ash|zsh|ksh)([ \\t\\r\\n]|\\z)");
    /** 스크립트를 읽는 만큼과, 열린 따옴표로 이어지는 줄까지 친 한 줄의 길이 — 그 너머는 데이터다. */
    private static final int SCRIPT_BYTES = 256 * 1024;
    private static final int SCRIPT_LINE_CHARS = 4000;
    private static final int SHOWN_LINES = 8;
    private static final int SHOWN_CHARS = 200;

    /**
     * 스크립트 안에서 그 이유를 치는 명령들: 다른 계정, 삭제, 무엇을 멈추는 것, 계정과 디스크, 다른 곳으로의 접속, 비밀값, 서버가 돌리는 것의 변경.
     * 쓰기·복사·설치일 뿐이거나 읽지 못하는 것은 여기 없다.
     */
    private static final Set<String> SCRIPT_ASKS = Set.of(
            "sudo", "sudoedit", "su", "doas", "pkexec", "runuser",
            "rm", "rmdir", "unlink", "shred", "truncate", "dd",
            "kill", "pkill", "killall", "reboot", "shutdown", "halt", "poweroff", "init", "telinit",
            "umount", "mount", "fdisk", "sfdisk", "gdisk", "parted", "wipefs", "mkswap", "blkdiscard", "cryptsetup",
            "useradd", "userdel", "usermod", "groupadd", "groupdel", "adduser", "deluser", "passwd", "chpasswd", "visudo",
            "ssh", "scp", "sftp", "nc", "ncat", "netcat", "socat", "telnet", "ftp", "lftp", "ssh-copy-id",
            "sops", "age", "ansible-vault", "ssh-keygen", "ssh-add",
            "systemctl", "service", "crontab", "sysctl", "iptables", "ip6tables", "nft", "ufw",
            "terraform", "ansible", "ansible-playbook", "ansible-pull", "gh", "gcloud", "gsutil");
    private static final Pattern CONTAINER_ASKS =
            Pattern.compile("^(up|down|start|stop|restart|kill|rm|rmi|pause|unpause|prune|push|stack|swarm)\\z");
    /** 이 단어 중 하나와 함께일 때만 치는 것들: 빌드·복사·읽기는 치지 않는다. */
    private static final Map<String, Pattern> SCRIPT_ASKS_WITH = Map.of(
            "git", Pattern.compile("^(push|clean|reset)\\z"),
            "docker", CONTAINER_ASKS,
            "podman", CONTAINER_ASKS,
            "docker-compose", CONTAINER_ASKS);
    private static final Pattern LOCAL_URL = Pattern.compile("^(https?://)?(?![^/?#]*@)(localhost|127\\.0\\.0\\.1|\\[::1\\])([:/]|\\z)");
    /** rsync 가 다른 호스트의 자리로 읽는 단어. */
    private static final Pattern RSYNC_REMOTE = Pattern.compile("^(rsync://|[^-/:][^/:]*:)");
    private static final Pattern BRACED_VARIABLE = Pattern.compile("\\$\\{[^}]*\\}");
    private static final Pattern FUNCTION_NAME =
            Pattern.compile("(?:^|\\n)[ \\t]*(?:function[ \\t]+)?([A-Za-z_][A-Za-z0-9_-]*)[ \\t]*\\(\\)");
    private static final Pattern HEREDOC_START =
            Pattern.compile("^<<(<|(-?)[ \\t]*(?:'([^'\\n]+)'|\"([^\"\\n]+)\"|\\\\?([A-Za-z0-9_.-]+)))");
    private static final Pattern SUBSTITUTION_START = Pattern.compile("`|[$<>]\\(");
    private static final Pattern SCRIPT_CURL_SENDS = Pattern.compile("^(data|form|json|upload-file)");

    /** here-document 하나: 끝 표시, 본문 앞줄의 번호, 본문. */
    private record ScriptDoc(String word, int at, String body) {
    }

    /** 스크립트의 한 줄 — 첫 줄의 번호, 글, 그 here-document 들. */
    private record ScriptLine(int at, String text, List<ScriptDoc> docs) {
    }

    private record DocStart(String word, boolean tabs) {
    }

    private record FoundLine(int at, String line, VerdictReason reason) {
    }

    /** 명령이 시작할 수 있는 자리에서 자른 스크립트: 열린 따옴표나 끝의 역슬래시로 이어지는 줄은 한 줄로, here-document 는 따로. */
    private static List<ScriptLine> scriptLines(String text) {
        List<String> raw = Arrays.stream(text.split("\n", -1)).map(l -> l.endsWith("\r") ? l.substring(0, l.length() - 1) : l).toList();
        List<ScriptLine> out = new ArrayList<>();
        // 앞의 탭을 뗀 줄들과, 각 줄이 마지막으로 나오는 자리: 끝 표시가 오기는 하는지 끝까지 찾지 않고 안다.
        List<String> untabbed = raw.stream().map(CommandRules::withoutLeadingTabs).toList();
        Map<String, Integer> lastRaw = lastAt(raw);
        Map<String, Integer> lastUntabbed = lastAt(untabbed);
        int i = 0;
        while (i < raw.size()) {
            int from = i;
            char quote = 0;
            boolean ansi = false;
            StringBuilder whole = new StringBuilder();
            boolean closed = false;
            List<DocStart> starts = new ArrayList<>();
            while (!closed && i < raw.size() && whole.length() + raw.get(i).length() <= SCRIPT_LINE_CHARS) {
                String l = raw.get(i);
                whole.append(i == from ? "" : "\n").append(l);
                i++;
                boolean goesOn = false;
                for (int k = 0; k < l.length(); k++) {
                    char ch = l.charAt(k);
                    if (quote == '\'') {
                        if (ansi && ch == '\\') {
                            k++;
                        } else if (ch == '\'') {
                            quote = 0;
                        }
                    } else if (ch == '\\') {
                        goesOn = k == l.length() - 1;
                        k++;
                    } else if (quote == '"') {
                        if (ch == '"') {
                            quote = 0;
                        }
                    } else if (ch == '\'' || ch == '"') {
                        quote = ch;
                        ansi = k > 0 && l.charAt(k - 1) == '$';
                    } else if (ch == '#' && (k == 0 || " \t;&|(".indexOf(l.charAt(k - 1)) >= 0)) {
                        break;
                    } else if (ch == '<' && k + 1 < l.length() && l.charAt(k + 1) == '<') {
                        Matcher m = HEREDOC_START.matcher(l.substring(k, Math.min(l.length(), k + SHOWN_CHARS)));
                        boolean found = m.find();
                        if (found && !"<".equals(m.group(1))) {
                            String word = m.group(3) != null ? m.group(3) : m.group(4) != null ? m.group(4) : m.group(5);
                            starts.add(new DocStart(word, "-".equals(m.group(2))));
                        }
                        k += found ? m.group().length() - 1 : 1;
                    }
                }
                closed = quote == 0 && !goesOn;
            }
            if (!closed) {
                // 너무 길거나 닫히지 않는다: 열린 따옴표는 그 줄에만 있는 홀로 선 따옴표로 읽는다.
                if (quote != 0) {
                    i = from + 1;
                } else if (i == from) {
                    i++;
                }
                continue;
            }
            List<ScriptDoc> docs = new ArrayList<>();
            for (DocStart s : starts) {
                List<String> lines = s.tabs() ? untabbed : raw;
                if ((s.tabs() ? lastUntabbed : lastRaw).getOrDefault(s.word(), -1) < i) {
                    break;
                }
                int j = i;
                while (!lines.get(j).equals(s.word())) {
                    j++;
                }
                docs.add(new ScriptDoc(s.word(), i, String.join("\n", raw.subList(i, j))));
                i = j + 1;
            }
            out.add(new ScriptLine(from + 1, whole.toString(), docs));
        }
        return out;
    }

    private static Map<String, Integer> lastAt(List<String> lines) {
        Map<String, Integer> at = new HashMap<>();
        for (int k = 0; k < lines.size(); k++) {
            at.put(lines.get(k), k);
        }
        return at;
    }

    private static String withoutLeadingTabs(String l) {
        int k = 0;
        while (k < l.length() && l.charAt(k) == '\t') {
            k++;
        }
        return l.substring(k);
    }

    /** 스크립트의 한 명령에서 치는 첫 이유, 없으면 null. {@code own} 은 그 스크립트의 함수 이름들이다. */
    private static VerdictReason weightyWords(List<ShellWord> words, Set<String> own, int depth) {
        if (depth > MAX_DEPTH) {
            return null;
        }
        List<ShellWord> ws = withoutReservedLeading(words);
        int k = 0;
        while (k < ws.size() && test(ASSIGNMENT, ws.get(k).raw)) {
            k++;
        }
        ws = ws.subList(k, ws.size());
        if (ws.isEmpty() || ws.get(0).dollar || ws.get(0).glob || ws.get(0).brace) {
            return null;
        }
        ShellWord first = ws.get(0);
        List<ShellWord> args = ws.subList(1, ws.size());
        String name = first.text.substring(first.text.lastIndexOf('/') + 1);
        if (own.contains(name)) {
            return null;
        }
        if (name.equals("exec")) {
            return weightyWords(from(args, skipOptions(args, List.of("-a"))), own, depth + 1);
        }
        // WRAPPERS 보다 먼저: 거기의 env 는 바꾸는 변수에서 멈추는데, 여기서 치는 것은 그 뒤의 명령이다.
        if (name.equals("env")) {
            int at = skipOptions(args, List.of("-u", "--unset", "-C", "--chdir", "-a", "--argv0"));
            while (at < args.size() && (args.get(at).text.equals("-") || args.get(at).text.contains("="))) {
                at++;
            }
            return weightyWords(from(args, at), own, depth + 1);
        }
        Wrapper wrapper = WRAPPERS.get(name);
        if (wrapper != null) {
            return wrapper.run(args) instanceof Integer at ? weightyWords(from(args, at), own, depth + 1) : null;
        }
        if (name.equals("xargs")) {
            return weightyWords(from(args, skipOptions(args, XARGS_TAKES_VALUE)), own, depth + 1);
        }
        if (name.equals("find")) {
            if (args.stream().anyMatch(a -> a.text.equals("-delete"))) {
                return base("-delete", "find 의 -delete 는 찾은 파일을 지워요.").orKind(AskKind.DELETE);
            }
            int at = IntStream.range(0, args.size())
                    .filter(i -> List.of("-exec", "-execdir", "-ok", "-okdir").contains(args.get(i).text)).findFirst().orElse(-1);
            return at < 0 ? null : weightyWords(from(args, at + 1), own, depth + 1);
        }
        if (POSIX_SHELLS.contains(name)) {
            Integer at = shellCodeAt(args);
            return at == null || at >= args.size() ? null : weightyCode(args.get(at).text, own, depth + 1);
        }
        if (name.equals("curl")) {
            Scan s = scan(args, CURL_VALUE, CURL_LONG_VALUE);
            boolean sends = List.of("d", "F", "T").stream().anyMatch(s.shortSet::contains) || s.longs.stream().anyMatch(l -> test(SCRIPT_CURL_SENDS, l));
            return sends && args.stream().noneMatch(a -> test(LOCAL_URL, a.text))
                    ? base(first.raw, "curl 이 다른 곳에 데이터를 보내요.").orKind(AskKind.REMOTE) : null;
        }
        if (name.equals("rsync")) {
            return args.stream().anyMatch(a -> test(RSYNC_REMOTE, BRACED_VARIABLE.matcher(a.text).replaceAll("x")))
                    ? base(first.raw, "rsync 가 다른 서버와 파일을 주고받아요.").orKind(AskKind.REMOTE) : null;
        }
        // `kill -0` 은 그 프로세스가 있는지 물을 뿐이다.
        if (name.equals("kill") && !args.isEmpty() && args.get(0).text.equals("-0")) {
            return null;
        }
        Pattern needed = SCRIPT_ASKS_WITH.get(name);
        if (needed != null ? args.stream().noneMatch(a -> test(needed, a.text)) : !SCRIPT_ASKS.contains(name)) {
            return null;
        }
        return wordsReasons(ws, depth, false, false).stream()
                .filter(r -> !r.why().equals(EXPANDS_WHY) && !r.why().equals(GLOB_WHY) && !r.why().equals(TMP_WHY)).findFirst().orElse(null);
    }

    private static List<ShellWord> from(List<ShellWord> args, int at) {
        return at >= args.size() ? List.of() : args.subList(at, args.size());
    }

    /** 스크립트의 한 줄에서 치는 첫 이유. 규칙이 읽지 못하는 줄은 첫 치환 앞까지만 읽는다. */
    private static VerdictReason weightyCode(String code, Set<String> own, int depth) {
        if (depth > MAX_DEPTH) {
            return null;
        }
        ShellRead read = readShell(code);
        if (!read.ok()) {
            Matcher m = SUBSTITUTION_START.matcher(code);
            int cut = m.find() ? m.start() : -1;
            if (cut <= 0) {
                return null;
            }
            char before = code.charAt(cut - 1);
            read = readShell(code.substring(0, before == '"' || before == '\'' ? cut - 1 : cut));
            if (!read.ok()) {
                return null;
            }
        }
        for (SimpleCommand c : read.commands()) {
            VerdictReason r = weightyWords(c.words, own, depth);
            if (r != null) {
                return r;
            }
        }
        for (String s : read.substitutions()) {
            VerdictReason r = weightyCode(s, own, depth + 1);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private static List<FoundLine> weightyLines(String text, int before, Set<String> own) {
        List<FoundLine> out = new ArrayList<>();
        for (ScriptLine l : scriptLines(text)) {
            StringBuilder b = new StringBuilder(l.text());
            l.docs().forEach(d -> b.append('\n').append(d.word()));
            String code = b.toString();
            VerdictReason reason = weightyCode(code, own, 0);
            if (reason != null) {
                String[] lines = l.text().split("\n", -1);
                int k = IntStream.range(0, lines.length).filter(i -> lines[i].contains(reason.part())).findFirst().orElse(0);
                StringBuilder line = new StringBuilder(lines[k]);
                for (int n = k; n < lines.length - 1 && lines[n].endsWith("\\"); n++) {
                    line.setCharAt(line.length() - 1, ' ');
                    line.append(lines[n + 1]);
                }
                out.add(new FoundLine(before + l.at() + k, line.toString(), reason));
                continue;
            }
            if (l.docs().isEmpty()) {
                continue;
            }
            ShellRead read = readShell(code);
            if (read.ok() && read.commands().stream().anyMatch(c -> heredocShell(c) != null)) {
                l.docs().forEach(d -> out.addAll(weightyLines(d.body(), before + d.at(), own)));
            }
        }
        return out;
    }

    private static String shownLine(String line) {
        String t = line.replaceAll("[ \\t]+", " ").replaceAll("^ | \\z", "");
        if (t.length() <= SHOWN_CHARS) {
            return t;
        }
        return t.substring(0, Character.isHighSurrogate(t.charAt(SHOWN_CHARS - 1)) ? SHOWN_CHARS - 1 : SHOWN_CHARS) + "…";
    }

    /**
     * 올리는 셸 스크립트에서 어디에 쳐도 묻는 줄들 — 이름으로도 첫 줄로도 셸 스크립트가 아닌 파일이면 없다. 실수를 잡는 것이지 숨긴 것을 잡는 것이
     * 아니다: 다른 언어의 코드, 변수가 든 이름이나 명령, 규칙이 읽지 못하는 줄은 지나친다. {@code run}: 이름이 무엇이든, 쓰는 그 줄이 셸에 준다.
     */
    static List<VerdictReason> scriptReasons(String path, byte[] content, boolean run) {
        boolean named = run || SCRIPT_NAME.matcher(path).find();
        if (!named && !(content.length > 1 && content[0] == '#' && content[1] == '!')) {
            return List.of();
        }
        String head = new String(content, 0, Math.min(content.length, SCRIPT_BYTES), StandardCharsets.UTF_8);
        if (!named && !SCRIPT_SHEBANG.matcher(head).find()) {
            return List.of();
        }
        String text = content.length > SCRIPT_BYTES ? head.substring(0, head.lastIndexOf('\n') + 1) : head;
        Set<String> own = FUNCTION_NAME.matcher(text).results().map(m -> m.group(1)).collect(Collectors.toSet());
        Map<String, VerdictReason> lines = new LinkedHashMap<>();
        for (FoundLine f : readingBoxLine(null, () -> weightyLines(text, 0, own))) {
            String part = shownLine(f.line());
            lines.putIfAbsent(part, new VerdictReason(part, "스크립트 " + f.at() + "번째 줄: " + f.reason().why(), VerdictReason.Source.BASE,
                    f.reason().kind()));
        }
        List<VerdictReason> all = List.copyOf(lines.values());
        if (all.size() <= SHOWN_LINES) {
            return all;
        }
        List<VerdictReason> rest = all.subList(SHOWN_LINES, all.size());
        return concat(all.subList(0, SHOWN_LINES), List.of(new VerdictReason("", "스크립트에 이런 줄이 " + rest.size() + "개 더 있어요.",
                VerdictReason.Source.BASE, rest.get(0).kind(), rest.stream().map(VerdictReason::kind).distinct().toList())));
    }
}
