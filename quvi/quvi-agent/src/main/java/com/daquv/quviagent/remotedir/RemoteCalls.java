package com.daquv.quviagent.remotedir;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.allowance.Scope;
import com.daquv.quviagent.commandrule.AlwaysAskPatterns;
import com.daquv.quviagent.commandrule.AskKind;
import com.daquv.quviagent.commandrule.CommandJudgement;
import com.daquv.quviagent.commandrule.CommandRules;
import com.daquv.quviagent.commandrule.CommandRulesService;
import com.daquv.quviagent.commandrule.RuleKind;
import com.daquv.quviagent.commandrule.VerdictReason;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 샌드박스의 {@code ssh}·{@code scp}·{@code secret} 이 문에 청한 것을 PC call 로 만든다(RD-I33, RD-C2, RD-C3). 호출은 곧바로 그 id·상태·판정으로
 * 답하고, 샌드박스는 그 뒤 결과를 묻는다.
 *
 * <p>계약 — 호출을 만들기 전의 문은 이 차례다: 값이 아직 돌 수 있는 대화를 이름한다(아니면 401), 지금 도는 턴이 대화를 만든 사람의 것이다, 별칭이
 * 대화의 원격 서버에 지금 있다, 그 사람이 그 호스트를 지금 쓸 수 있다(RD-I8), 그 사람의 앱이 어디든 연결돼 있다(RD-I10). 그다음 규칙이 늘
 * 판정한다(RD-I2) — 그 서버의 항상 승인받기 패턴과 함께(RD-I4), 판정을 건너뛰는 길은 없다. 거절은 말로 하고(403) 호출은 없다.
 *
 * <p>계약 — 비밀값 칸의 값은 이 서버에 오지 않는다(RD-I19): 칸을 쓰는 명령은 이름만 싣고, 규칙이 무엇이라 하든 묻는다(RD-I22).
 *
 * <p>계약 — {@code scp} 의 파일은 사람의 앱의 연결을 쥔 이 프로세스에만 머문다(DL-I14): 연결이 여기 없으면 파일 호출은 만들지 않는다. 가져온
 * 파일은 샌드박스가 한 번 받아 가면 없다.
 */
@Slf4j
@Service
public class RemoteCalls {

    /** 샌드박스의 명령 — {@code ssh}({@code exec}), 서버에서 가져오는 {@code scp}({@code pull}), 서버로 보내는 {@code scp}({@code push}), {@code secret}. */
    public enum Op {
        EXEC, PULL, PUSH, SECRET
    }

    /** 문을 부른 대화 — 그 주인과 지금 도는 턴을 일으킨 사람(없으면 null). */
    public record Caller(String sessionId, String ownerId, String askerId) {
    }

    /** 문의 답 — HTTP 상태와 본문. */
    public record Answer(int status, JsonNode body) {
    }

    static final String SHIP = "ship";
    static final String FLEET = "fleet";
    static final int COMMAND_MAX = 64 * 1024;
    static final int SECRET_ABOUT_MAX = 500;
    static final int SECRET_PREFIX_MAX = 64;
    static final Pattern ALIAS = Pattern.compile("[a-z0-9][a-z0-9-]{0,31}");
    static final Pattern SECRET_NAME = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    // 제어 문자(C0 — 탭과 줄바꿈 포함, DEL, C1) — 비밀값 창이 한 줄로 보이는 것에는 없다.
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1f\\x7f-\\x9f]");

    // 호출을 만들기 전의 거절 — 에이전트에게 그대로 보이며, 저마다 사람이 무엇을 해야 하는지 말한다.
    static String tokenRefused() {
        return Words.say("remote.tokenRefused");
    }

    static String notMakersTurn() {
        return Words.say("remote.notMakersTurn");
    }

    static String notLinked() {
        return Words.say("remote.notLinked");
    }

    static String secretNotLinked() {
        return Words.say("remote.secretNotLinked");
    }

    static String badCommand() {
        return Words.say("remote.badCommand");
    }

    static String longCommand() {
        return Words.say("remote.longCommand", "max", COMMAND_MAX);
    }

    static String badSecretName() {
        return Words.say("remote.badSecretName");
    }

    static String badAbout() {
        return Words.say("remote.badAbout", "max", SECRET_ABOUT_MAX);
    }

    static String badPrefix() {
        return Words.say("remote.badPrefix", "max", SECRET_PREFIX_MAX);
    }

    static String badFile() {
        return Words.say("remote.badFile");
    }

    static String bigFile() {
        return Words.say("remote.bigFile", "max", PcCalls.FILE_MAX_BYTES);
    }

    // 파일은 사람의 앱의 연결을 쥔 인스턴스에만 잠시 머문다 — 이 인스턴스가 그 연결을 쥐지 않으면 앱이 그 파일에 닿지 못한다(RD-A10).
    static String filesNotHere() {
        return Words.say("remote.filesNotHere");
    }

    static String pulledElsewhere() {
        return Words.say("remote.pulledElsewhere");
    }

    static String noDir(String alias) {
        return Words.say("remote.noDir", "alias", alias);
    }

    static String unusable(String alias, String host, String why) {
        return Words.say("remote.unusable", "alias", alias, "host", host, "why", why);
    }

    static String secretOnServer(String alias, String host) {
        return Words.say("remote.secretOnServer", "alias", alias, "host", host);
    }

    /** 칸을 쓰는 명령을 묻는 이유 — 앱이 같은 이름에 같은 말을 내므로(core/secrets.ts) 창에는 한 번만 보인다. */
    static VerdictReason secretReason(List<String> names) {
        return new VerdictReason("", Words.say("remote.asksSecret", "names", String.join(", ", names)),
                VerdictReason.Source.BASE, AskKind.SECRET_SLOT);
    }

    /** sudo 를 쓰는 명령을 묻는 이유 — 앱의 SUDO_REASON 과 같은 말이다. */
    static VerdictReason sudoReason() {
        return new VerdictReason("sudo",
            Words.say("remote.asksSudo"), VerdictReason.Source.BASE, AskKind.PRIVILEGE);
    }

    private final RemoteCallToken tokens;
    private final SessionOwners owners;
    private final QuringSessionRemoteDirRepository rows;
    private final SessionRemoteDirs dirs;
    private final CustomerDomainStore domains;
    private final NativeLinks links;
    private final CommandRulesService rules;
    private final AlwaysAskPatterns patterns;
    private final Allowances allowances;
    private final PcCalls calls;

    RemoteCalls(RemoteCallToken tokens, SessionOwners owners, QuringSessionRemoteDirRepository rows, SessionRemoteDirs dirs,
                CustomerDomainStore domains, NativeLinks links, CommandRulesService rules, AlwaysAskPatterns patterns,
                Allowances allowances, PcCalls calls) {
        this.tokens = tokens;
        this.owners = owners;
        this.rows = rows;
        this.dirs = dirs;
        this.domains = domains;
        this.links = links;
        this.rules = rules;
        this.patterns = patterns;
        this.allowances = allowances;
        this.calls = calls;
    }

    /** {@code Authorization: Bearer <값>} 의 대화 — 값이 우리 것이 아니거나 대화가 더는 돌 수 없으면 비어 있다(401). */
    public Optional<Caller> caller(String authorization) {
        String bearer = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7).trim() : null;
        return tokens.sessionOf(bearer).flatMap(id -> owners.of(id)
                .filter(s -> s.state() == SessionOwners.State.ACTIVE && s.ownerId() != null)
                .map(s -> new Caller(id, s.ownerId(), s.askerId())));
    }

    /** 명령 하나 — 만든 호출(곧바로 그 상태) 또는 만들지 않은 까닭. */
    public Answer make(Caller caller, Op op, JsonNode body) {
        // 대화의 원격 서버와 칸은 만든 사람의 것이고 그 사람의 계정으로 돈다 — 다른 참가자의 턴은 그것을 그 사람으로 움직일 수 없다(RD-I8).
        if (caller.askerId() == null || !caller.askerId().equals(caller.ownerId())) {
            return refused(notMakersTurn());
        }
        return op == Op.SECRET ? secret(caller, body) : onDir(caller, op, body);
    }

    private Answer onDir(Caller caller, Op op, JsonNode body) {
        String alias = text(body, "alias");
        Optional<QuringSessionRemoteDir> row = ALIAS.matcher(alias).matches()
                ? rows.findById(new QuringSessionRemoteDir.Key(caller.sessionId(), alias)) : Optional.empty();
        if (row.isEmpty()) {
            return refused(noDir(alias));
        }
        String host = row.get().getHost();
        String dir = row.get().getDir();
        Optional<SessionRemoteDirs.Candidate> candidate = dirs.candidates(caller.ownerId()).stream()
                .filter(c -> c.host().equals(host)).findFirst();
        if (candidate.isEmpty() || !candidate.get().usable()) {
            String why = candidate.map(SessionRemoteDirs.Candidate::reason).orElse(null);
            return refused(unusable(alias, host, why != null ? why : Words.say("dirs.hostUnusable")));
        }
        if (!reached(caller)) {
            return refused(op == Op.EXEC ? notLinked() : filesNotHere());
        }
        boolean fleet = FLEET.equals(candidate.get().kind());
        if (op != Op.EXEC) {
            return file(caller, op, body, alias, host, dir, fleet);
        }
        JsonNode raw = body.get("command");
        String command = raw != null && raw.isTextual() ? raw.asText() : "";
        if (command.isBlank() || command.indexOf('\0') >= 0) {
            return refused(badCommand());
        }
        if (command.length() > COMMAND_MAX) {
            return refused(longCommand());
        }
        Optional<List<String>> secrets = secretNamesOf(body.get("secrets"));
        if (secrets.isEmpty()) {
            return refused(badSecretName());
        }
        if (!fleet && !secrets.get().isEmpty() && runsOnServer(host)) {
            // 그 도메인의 세션은 quring 이 보관한 계정으로 quring 에서 돈다(RD-I31) — 칸의 값은 사람의 PC 밖으로 나가지 않으므로 거기서는 쓰지 못한다(RD-I24).
            return refused(secretOnServer(alias, host));
        }
        ObjectNode args = JsonMappers.DEFAULT.createObjectNode().put("command", command).put("dir", dir).put("alias", alias);
        if (!secrets.get().isEmpty()) {
            ArrayNode names = args.putArray("secrets");
            secrets.get().forEach(names::add);
        }
        RuleKind ruleKind = fleet ? RuleKind.FLEET : RuleKind.CUSTOMER;
        CommandJudgement judged = rules.judge(ruleKind, PcCalls.REMOTE_EXEC, Map.of("command", command), patterns.of(ruleKind, host), dir);
        if (judged.verdict() == CommandJudgement.Verdict.ASK
                && remembered(new Scope(caller.ownerId(), caller.sessionId(), fleet ? FLEET : SHIP, host, dir, command))) {
            // 사람이 이 명령을 다시 묻지 않기로 했다(RD-I6) — 항상 승인받기 패턴은 그래도 묻는다. 앱도 자기 것으로 한 번 더 본다.
            judged = rules.judge(ruleKind, PcCalls.REMOTE_EXEC, Map.of("command", command), patterns.of(ruleKind, host), dir, true);
        }
        CommandJudgement judgement = judged;
        if (!secrets.get().isEmpty()) {
            judgement = ask(List.of(secretReason(secrets.get())), judgement);
        }
        if (CommandRules.runsSudo(command)) {
            judgement = ask(List.of(sudoReason()), judgement);
        }
        boolean auto = judgement.verdict() == CommandJudgement.Verdict.AUTO;
        List<String> requires = new ArrayList<>(List.of("remote"));
        if (!secrets.get().isEmpty()) {
            requires.add("secret");
        }
        if (fleet && !auto) {
            requires.add("ask-fleet");
        }
        return create(caller, fleet ? FLEET : SHIP, PcCalls.REMOTE_EXEC, host, args, auto, judgement, requires, null);
    }

    // 이어진 PC 가운데 하나에라도 서 있는가 — 다른 PC 에만 선 것은 치지 않는다(RD-I6). 앱이 다시 시작하는 중이라 이어진 PC 를 모르면 가져갈 때 가른다.
    private boolean remembered(Scope scope) {
        Set<String> on = allowances.standsOn(scope);
        if (on.isEmpty()) {
            return false;
        }
        List<NativeLinks.Device> linked = links.devicesAnywhere(scope.userId());
        return linked.isEmpty() || linked.stream().anyMatch(d -> on.contains(d.device()));
    }

    // 새 버전으로 다시 시작하는 앱은 곧 돌아오고, 이 인스턴스가 교체되는 중이면 다른 인스턴스로 돌아온다 — 그 사이의 호출도 거절하지 않고 대기열에서 앱을 기다린다.
    private boolean reached(Caller caller) {
        return links.isReachable(caller.ownerId());
    }

    // scp 한 번 — 경로는 디렉토리에 맞춰 풀고, 보낼 파일은 base64 를 풀어 20 MB 안인지 본다. 가져오기는 읽기로, 보내기는 쓰기로 판정한다.
    private Answer file(Caller caller, Op op, JsonNode body, String alias, String host, String dir, boolean fleet) {
        JsonNode rawPath = body.get("path");
        String typed = rawPath != null && rawPath.isTextual() ? rawPath.asText() : null;
        RemotePaths.Resolved p = RemotePaths.resolve(dir, typed);
        if (p.refused() != null) {
            return refused(p.refused());
        }
        byte[] content = null;
        if (op == Op.PUSH) {
            // 적은 그대로도, 푼 뒤에도 — `dir/` 이나 `..` 는 디렉토리를 이름하지 쓸 파일이 아니다.
            String notAFile = RemotePaths.notAFile(typed);
            if (notAFile == null) {
                notAFile = RemotePaths.notAFile(p.path());
            }
            if (notAFile != null) {
                return refused(notAFile);
            }
            JsonNode raw = body.get("contentBase64");
            if (raw == null || !raw.isTextual()) {
                return refused(badFile());
            }
            if (raw.asText().length() > PcCalls.base64Length(PcCalls.FILE_MAX_BYTES)) {
                return refused(bigFile());
            }
            content = PcCalls.decodeBase64(raw.asText());
            if (content == null) {
                return refused(badFile());
            }
            if (content.length > PcCalls.FILE_MAX_BYTES) {
                return refused(bigFile());
            }
        }
        String kind = op == Op.PULL ? PcCalls.REMOTE_PULL : PcCalls.REMOTE_PUSH;
        ObjectNode args = JsonMappers.DEFAULT.createObjectNode().put("path", p.path()).put("dir", dir);
        if (content != null) {
            args.put("size", content.length);
        }
        args.put("alias", alias);
        RuleKind ruleKind = fleet ? RuleKind.FLEET : RuleKind.CUSTOMER;
        CommandJudgement judgement = rules.judge(ruleKind, kind, Map.of("path", p.path()), patterns.of(ruleKind, host), dir, content);
        boolean auto = judgement.verdict() == CommandJudgement.Verdict.AUTO;
        List<String> requires = new ArrayList<>(List.of("remote"));
        if (fleet && !auto) {
            requires.add("ask-fleet");
        }
        return create(caller, fleet ? FLEET : SHIP, kind, host, args, auto, judgement, requires, content);
    }

    private boolean runsOnServer(String host) {
        return domains.find(host).map(d -> "password".equals(d.auth())).orElse(false);
    }

    private Answer secret(Caller caller, JsonNode body) {
        String name = text(body, "name");
        if (!SECRET_NAME.matcher(name).matches()) {
            return refused(badSecretName());
        }
        String about = text(body, "about").strip();
        if (about.isEmpty() || about.length() > SECRET_ABOUT_MAX || CONTROL.matcher(about).find()) {
            return refused(badAbout());
        }
        JsonNode prefix = body.get("startsWith");
        if (prefix != null && !prefix.isNull()
                && (!prefix.isTextual() || prefix.asText().length() > SECRET_PREFIX_MAX || CONTROL.matcher(prefix.asText()).find())) {
            return refused(badPrefix());
        }
        if (!reached(caller)) {
            return refused(secretNotLinked());
        }
        ObjectNode args = JsonMappers.DEFAULT.createObjectNode().put("name", name).put("about", about);
        if (prefix != null && prefix.isTextual() && !prefix.asText().isEmpty()) {
            args.put("startsWith", prefix.asText());
        } else {
            args.putNull("startsWith");
        }
        // 서버가 없는 호출 — 사람 자신의 것이라 어느 도메인의 쓰임도 묻지 않는다(RD-A16). 판정은 늘 묻는 것이다.
        CommandJudgement judgement = new CommandJudgement(CommandJudgement.Verdict.ASK, List.of(), null);
        return create(caller, SHIP, PcCalls.SECRET_REQUEST, name, args, false, judgement, List.of("secret"), null);
    }

    private Answer create(Caller caller, String server, String kind, String target, ObjectNode args, boolean auto,
                          CommandJudgement judgement, List<String> requires, byte[] push) {
        JsonNode judged = JsonMappers.DEFAULT.valueToTree(judgement);
        String id;
        try {
            id = calls.create(new PcCalls.NewCall(caller.sessionId(), caller.ownerId(), server, kind, target, args, auto, judged, requires,
                    judgement.askKinds()), push);
        } catch (PcCalls.Refused e) {
            log.warn("[remote] call refused by the queue session={} kind={}: {}", caller.sessionId(), kind, e.getMessage());
            return refused(Words.say("remote.queueRefused"));
        }
        // 명령과 출력은 남기지 않는다 — 누가·어느 대화·무슨 종류·판정만.
        log.info("[remote] call made id={} kind={} server={} verdict={} asked={} session={}", id, kind, server, judgement.verdict().wire(),
                String.join(".", judgement.askKinds()), caller.sessionId());
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode().put("id", id).put("status", auto ? "waiting" : "asking");
        out.set("judgement", judged);
        return new Answer(200, out);
    }

    /**
     * 이 대화의 호출 하나가 지금까지 어떻게 됐는가(RD-C2) — 상태는 계약의 말로, 판정, 끝났으면 그 결과. 이 대화의 quring 자신의 호출이 아니면 비어
     * 있다(404). 끝난 결과를 읽으면 거둔 것이라 대화에 따로 알리지 않는다(RD-I12).
     */
    public Optional<JsonNode> answer(Caller caller, String id) {
        if (id == null || !id.matches("[0-9a-f]{8,64}")) {
            return Optional.empty();
        }
        return calls.collect(id, caller.sessionId()).map(o -> {
            ObjectNode out = view(o);
            if (PcCalls.REMOTE_PULL.equals(o.kind()) && "done".equals(out.path("status").asText())) {
                // 가져온 파일은 이 답에 실려 샌드박스로 간다 — 실은 뒤에는 두지 않는다. 이 프로세스에 없거나 이미 대화에 알렸으면 명령에게는 실패다.
                Optional<byte[]> file = calls.takePulled(id);
                if (file.isPresent()) {
                    out.put("contentBase64", Base64.getEncoder().encodeToString(file.get()));
                } else {
                    out.put("status", "failed").put("stdout", "").put("error", pulledElsewhere());
                }
            }
            return out;
        });
    }

    static ObjectNode view(PcCalls.Own o) {
        String status = switch (o.status()) {
            case "pending" -> o.unasked() ? "waiting" : "asking";
            case "approved" -> "running";
            case "done", "failed", "rejected", "expired" -> o.status();
            default -> "failed";
        };
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode().put("id", o.id()).put("status", status);
        if (o.judgement() != null) {
            out.set("judgement", o.judgement());
        }
        JsonNode r = o.result() == null ? JsonMappers.DEFAULT.createObjectNode() : o.result();
        if (status.equals("done") || status.equals("failed")) {
            JsonNode exit = r.get("exitCode");
            if (exit != null && exit.isInt()) {
                out.put("exitCode", exit.asInt());
            } else {
                out.putNull("exitCode");
            }
            if (PcCalls.SECRET_REQUEST.equals(o.kind())) {
                out.put("stdout", status.equals("done") ? secretLine(o.arguments(), r) : "").put("stderr", "");
            } else {
                out.put("stdout", r.path("stdout").asText("")).put("stderr", r.path("stderr").asText(""));
            }
            out.put("cut", r.path("cut").asInt(0));
            if (r.hasNonNull("error")) {
                out.put("error", r.get("error").asText());
            } else {
                out.putNull("error");
            }
        }
        if (status.equals("rejected")) {
            if (o.refusal() != null) {
                out.put("reason", o.refusal());
            } else {
                out.putNull("reason");
            }
        }
        return out;
    }

    /** 사람이 칸에 값을 넣었을 때 {@code secret} 이 쓰는 한 줄 — 칸·길이·앞부분 확인·쓰는 법. 값은 이 서버에 없다. */
    static String secretLine(JsonNode args, JsonNode result) {
        String name = args == null ? "" : args.path("name").asText("");
        String prefix = args != null && args.path("startsWith").isTextual() ? args.get("startsWith").asText() : null;
        Integer length = result.path("length").isInt() ? result.get("length").asInt() : null;
        Boolean startsWithOk = result.path("startsWithOk").isBoolean() ? result.get("startsWithOk").asBoolean() : null;
        String check = prefix == null || startsWithOk == null ? ""
                : startsWithOk ? Words.say("remote.startsWith", "prefix", prefix) : Words.say("remote.startsNotWith", "prefix", prefix);
        return Words.say("remote.secretGiven", "name", name, "length", (length == null ? "" : Words.say("remote.secretLength", "length", length)), "check", check);
    }

    // 규칙의 판정 앞에 이유를 더해 늘 묻게 한다 — 기억한 승인도, 사내 박스의 바로 실행도 이것을 넘지 못한다.
    private static CommandJudgement ask(List<VerdictReason> first, CommandJudgement j) {
        List<VerdictReason> reasons = new ArrayList<>(first);
        reasons.addAll(j.reasons());
        return new CommandJudgement(CommandJudgement.Verdict.ASK, reasons, null);
    }

    /** {@code secrets}: 없거나 비면 없음, 아니면 칸 이름의 목록(한 번씩). 이름이 아닌 것이 있으면 비어 있다. */
    static Optional<List<String>> secretNamesOf(JsonNode raw) {
        if (raw == null || raw.isNull()) {
            return Optional.of(List.of());
        }
        if (!raw.isArray()) {
            return Optional.empty();
        }
        List<String> names = new ArrayList<>();
        for (JsonNode n : raw) {
            if (!n.isTextual() || !SECRET_NAME.matcher(n.asText()).matches()) {
                return Optional.empty();
            }
            if (!names.contains(n.asText())) {
                names.add(n.asText());
            }
        }
        return Optional.of(List.copyOf(names));
    }

    static Answer refused(String words) {
        return new Answer(403, refusal(words));
    }

    static ObjectNode refusal(String words) {
        return JsonMappers.DEFAULT.createObjectNode().put("ok", false).put("refused", words);
    }

    private static String text(JsonNode body, String field) {
        JsonNode v = body.get(field);
        return v != null && v.isTextual() ? v.asText() : "";
    }
}
