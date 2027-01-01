package com.daquv.quviagent.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.askorder.Ask;
import com.daquv.quviagent.askorder.AskOrder;
import com.daquv.quviagent.askorder.AskOrders;
import com.daquv.quviagent.askorder.AskText;
import com.daquv.quviagent.askorder.Asks;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCall;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.CallLines;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.Confirmations;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * Ask Order 로 물은 결정 — 답이 곧 서버의 쓰기인 물음. 받는 사람이 카드를 열면 물은 에이전트가 고른 도구를 <b>받는 사람으로</b> 부르고, 서버가
 * 그 사람에게 되묻는 것을 카드로 세운다. 누른 것은 그 사람의 이름으로 서버에 간다.
 *
 * <p>불변식: 사람이 카드에서 누르지 않은 쓰기는 없다 — 스스로 묻는다고 밝히지 않은 도구는 부르기 전에 quring 이 먼저 묻는다. 누른 것을 보내는
 * 동안은 {@link Asks#decide} 가 자리를 잡아 다른 답이 끼지 못하고, 보낸 뒤 어떻게 되었는지 모르면 다시 보내지 않는다.
 *
 * <p>계약: 물음은 저장하지 않는다. 화면이 서명한 글자({@code token})와 함께 들고 있다가 답에 실어 온다.
 */
@Slf4j
final class AskDecisions {

    static final String APPROVED = "approved";
    static final String DECLINED = "declined";
    private static final String PURPOSE = "ask-decision";
    // SignedPayloads 가 이보다 긴 글자를 열지 않는다.
    private static final int MAX_TOKEN = 8_192;
    private static final int MAX_ANSWER = 4_000;

    /** {@code card} 가 없으면 {@code message} 가 그 자리에 설 글이다. */
    record Opened(Entry.Confirmation card, String token, String state, String message, boolean ended) {

        static Opened said(String message) {
            return new Opened(null, null, null, message, false);
        }

        static Opened over(String message) {
            return new Opened(null, null, null, message, true);
        }
    }

    record Press(String token, String state, boolean approves, Map<String, Object> content) {
    }

    /** @param tool 이 문에서 부를 때의 이름 */
    private record Target(Ask ask, AskText.Decision decision, SessionService.ServerGate at, String tool, McpToolSpec spec,
                          String sessionId, String person) {

        String workflowId() {
            return AskCards.ID + ask.id();
        }

        String screenId() {
            return "screen-" + sessionId;
        }
    }

    private final Asks asks;
    private final AskOrders orders;
    private final AskCards cards;
    private final SessionService sessions;
    private final SubSessions subSessions;
    private final SignedPayloads signed;
    private final Duration ttl;

    AskDecisions(Asks asks, AskOrders orders, AskCards cards, SessionService sessions, SubSessions subSessions,
                 SignedPayloads signed, Duration ttl) {
        this.asks = asks;
        this.orders = orders;
        this.cards = cards;
        this.sessions = sessions;
        this.subSessions = subSessions;
        this.signed = signed;
        this.ttl = ttl;
    }

    /** 그 사람이 카드를 열었다 — 서버의 물음을 받아 세운다. 사람의 화면이 보낸 요청에서만 부른다. */
    Opened open(String sessionId, String person, String questionId) {
        Ask ask = cards.asked(sessionId, person, questionId);
        AskText.Decision decision = decisionOf(ask);
        cards.refuseUnlessTaken(asks.mayAnswer(ask.id(), person), person);
        return at(sessionId, person, ask, decision, said -> turnedAway(ask, person, said), this::ask);
    }

    /** 그 사람이 {@link #open} 의 카드에서 누른 것. 사람의 화면이 보낸 요청에서만 부른다. */
    Opened decide(String sessionId, String person, String questionId, Press press) {
        Ask ask = cards.asked(sessionId, person, questionId);
        AskText.Decision decision = decisionOf(ask);
        JsonNode ticket = signed.verify(PURPOSE, press.token())
                .filter(t -> t.path("q").asLong() == ask.id() && person.equals(t.path("p").asText())
                        && sessionId.equals(t.path("s").asText()) && t.path("r").asText().equals(digest(press.state())))
                .orElseThrow(() -> new SessionService.Rejected("confirmation.expired", words(person).decisionExpired()));
        Map<String, Object> content = contentOf(press, ticket);
        return at(sessionId, person, ask, decision, Opened::said, target -> send(target, press, ticket, content));
    }

    private static AskText.Decision decisionOf(Ask ask) {
        AskText.Decision decision = AskText.of(ask).decision();
        if (decision == null) {
            throw new SessionService.Rejected("request.invalid", "this ask is a question; answer it in words");
        }
        return decision;
    }

    // ===== 부를 곳 =====

    /** @param refused 서버가 도구 목록부터 거절했을 때의 끝 — 누른 뒤라면 다음 사람에게 넘기지 않는다 */
    private Opened at(String sessionId, String person, Ask ask, AskText.Decision decision,
                      Function<String, Opened> refused, Function<Target, Opened> then) {
        String unavailable = words(person).decisionUnavailable(decision.server(), decision.tool());
        if (!orders.allows(ask.orderId(), new AskOrder.Tool(decision.server(), decision.tool()))) {
            return turnedAway(ask, person, unavailable);
        }
        SessionService.ServerGate at = sessions.openGateTo(sessionId, person, decision.server()).orElse(null);
        if (at == null) {
            return turnedAway(ask, person, unavailable);
        }
        try {
            McpToolSpec spec = at.gate().listAllTools().stream()
                    .filter(t -> at.gate().ownToolName(t.name()).equals(decision.tool())).findFirst().orElse(null);
            // 읽기만 하는 도구는 답이 될 것이 없다.
            if (spec == null || spec.declaredReadOnly() || at.rules().turnsOff(spec.name())) {
                return turnedAway(ask, person, unavailable);
            }
            return then.apply(new Target(ask, decision, at, spec.name(), spec, sessionId, person));
        } catch (McpConsentRequired e) {
            return Opened.said(e.getMessage());
        } catch (ToolGate.ListUnavailable e) {
            if (e.rejection() != null) {
                return refused.apply(e.rejection().isBlank() ? unavailable : e.rejection());
            }
            log.warn("[ask] {} 의 서버 {} 의 도구를 읽지 못했다: {}", ask.id(), decision.server(), e.getMessage());
            throw new SessionService.Rejected("data.unavailable", "the server could not be reached");
        } finally {
            at.gate().close();
        }
    }

    // 이 사람은 정할 수 없다 — 그 말은 카드에 두고, 기다리지 않고 다음 사람에게 묻는다.
    private Opened turnedAway(Ask ask, String person, String said) {
        asks.turnedAway(ask.id(), person);
        cards.stand();
        return Opened.said(said);
    }

    // ===== 묻기 =====

    private Opened ask(Target t) {
        if (t.at().rules().asksFirst(t.tool()) || !t.at().server().asksBeforeWrites() && !t.spec().asksPerson()) {
            // 서버가 물을지 알 수 없다 — 부르기 전에 무엇을 부르는지로 먼저 묻는다.
            List<String> summary = new ArrayList<>(List.of(Words.say("card.call.lead", "tool", t.decision().tool())));
            summary.addAll(CallLines.files(t.spec().inputSchema(), t.decision().arguments()));
            return posed(t, ConfirmCard.call(summary, t.decision().arguments()), null, "", "", List.of(), Map.of(),
                    McpCall.newId());
        }
        ToolGate.Read read = t.at().gate().screen(t.workflowId(), t.tool(), t.decision().arguments(), null, null);
        if (read instanceof ToolGate.Read.Asked asked) {
            return posed(t, asked.ask(), asked.callId());
        }
        if (read instanceof ToolGate.Read.Done done) {
            // 스스로 묻는다던 서버가 묻지 않고 끝냈다 — 무엇이 되었는지 이 사람이 정한 것으로 치지 않는다.
            cards.refuseUnlessTaken(asks.decide(t.ask().id(), t.person()), t.person());
            unsure(t);
            return Opened.over(done.text());
        }
        if (read instanceof ToolGate.Read.Refused refused) {
            return turnedAway(t.ask(), t.person(), refused.text());
        }
        if (read instanceof ToolGate.Read.ActionRequired action) {
            return Opened.said(action.message());
        }
        ToolGate.Read.Unreachable unreachable = (ToolGate.Read.Unreachable) read;
        if (unreachable.rejection() != null) {
            return turnedAway(t.ask(), t.person(), rejected(t, unreachable));
        }
        log.warn("[ask] {} 의 서버가 답하지 않았다: {}", t.ask().id(), unreachable.reason());
        throw new SessionService.Rejected("data.unavailable", "the server could not be reached");
    }

    private Opened posed(Target t, McpCallResult.InputRequired asked, String callId) {
        ToolGate.Posed posed = t.at().gate().posed(t.tool(), asked.elicitation()).orElse(null);
        if (posed == null) {
            t.at().gate().screen(t.workflowId(), t.tool(), t.decision().arguments(), McpAnswer.decline(asked), callId);
            return turnedAway(t.ask(), t.person(), words(t.person())
                    .decisionUnavailable(t.decision().server(), t.decision().tool()));
        }
        // 다시 열면 앞의 화면은 쓰이지 않는다.
        sessions.dropScreen(t.workflowId(), t.screenId());
        Entry.Confirmation.Preview screen = t.at().gate().putScreen(t.workflowId(), t.screenId(), t.tool(),
                t.decision().arguments(), asked.elicitation());
        Map<String, Object> form = posed.card().form();
        List<String> fields = form.get("properties") instanceof Map<?, ?> properties
                ? properties.keySet().stream().map(String::valueOf).toList() : List.of();
        return posed(t, posed.card(), screen, asked.inputKey(), asked.requestState(), fields, posed.approve(), callId);
    }

    /**
     * @param inputKey 비었으면 서버가 아니라 quring 이 부르기 전에 묻는 것이다
     * @param callId   묻는 호출의 id — 누른 뒤의 호출이 잇는다
     */
    private Opened posed(Target t, ConfirmCard card, Entry.Confirmation.Preview screen,
                         String inputKey, String state, List<String> fields, Map<String, Object> approve,
                         String callId) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.put("q", t.ask().id()).put("p", t.person()).put("s", t.sessionId()).put("k", inputKey)
                .put("r", digest(state)).put("c", callId);
        body.set("f", JsonMappers.DEFAULT.valueToTree(fields));
        body.set("a", JsonMappers.DEFAULT.valueToTree(approve));
        String token = signed.sign(PURPOSE, body, ttl.toSeconds());
        if (token.length() > MAX_TOKEN) {
            log.warn("[ask] {} 의 물음이 너무 커 카드에 세우지 못했다", t.ask().id());
            return turnedAway(t.ask(), t.person(), words(t.person())
                    .decisionUnavailable(t.decision().server(), t.decision().tool()));
        }
        sessions.auditAsk(t.sessionId(), t.workflowId(), t.person(), AuditEntry.Action.CONFIRMATION_REQUESTED, t.tool(), t.workflowId(),
                null, callId, t.at().rules().asksFirst(t.tool()) ? AuditEntry.Basis.LIMIT : AuditEntry.Basis.RULE);
        // 어느 서버가 묻는지는 이 물음이 가리키는 등록에서 온다.
        ConfirmCard shown = card.withPreview(screen).withSource(t.at().server().name() + " ("
                + t.at().server().url().getHost() + ")");
        Entry.Confirmation entry = Confirmations.entry(AskCards.ID + t.ask().id(), t.decision().tool(), shown,
                System.currentTimeMillis() + ttl.toMillis(), "waiting", null);
        return new Opened(entry, token, state, null, false);
    }

    // ===== 보내기 =====

    private Opened send(Target t, Press press, JsonNode ticket, Map<String, Object> content) {
        cards.refuseUnlessTaken(asks.decide(t.ask().id(), t.person()), t.person());
        String callId = ticket.path("c").asText(null);
        audit(t, press.approves() ? AuditEntry.Action.CONFIRMATION_APPROVED : AuditEntry.Action.CONFIRMATION_REJECTED,
                callId);
        String inputKey = ticket.path("k").asText();
        if (!press.approves()) {
            if (!inputKey.isEmpty()) {
                t.at().gate().screen(t.workflowId(), t.tool(), t.decision().arguments(),
                        new McpAnswer(inputKey, press.state(), McpAnswer.DECLINE, Map.of()), callId);
            }
            return decided(t, DECLINED);
        }
        t.at().gate().decidedByPerson();
        ToolGate.Read read;
        try {
            read = t.at().gate().screen(t.workflowId(), t.tool(), t.decision().arguments(), inputKey.isEmpty() ? null
                    : new McpAnswer(inputKey, press.state(), McpAnswer.ACCEPT, withApproval(ticket, content)), callId);
        } catch (RuntimeException e) {
            log.warn("[ask] {} 의 결정을 보내다 끊겼다: {}", t.ask().id(), e.toString());
            return unsure(t);
        }
        if (read instanceof ToolGate.Read.Done) {
            return decided(t, answerText(content));
        }
        if (read instanceof ToolGate.Read.Unreachable unreachable && unreachable.rejection() == null) {
            log.warn("[ask] {} 의 결정이 어떻게 되었는지 모른다: {}", t.ask().id(), unreachable.reason());
            return unsure(t);
        }
        asks.reopen(t.ask().id(), t.person());
        if (read instanceof ToolGate.Read.Asked again) {
            return posed(t, again.ask(), again.callId());
        }
        return Opened.said(read instanceof ToolGate.Read.Refused refused ? refused.text()
                : read instanceof ToolGate.Read.ActionRequired action ? action.message()
                : rejected(t, (ToolGate.Read.Unreachable) read));
    }

    // 모르는 도구라는 답은 서버의 영어 글 대신 우리 글로 말한다.
    private String rejected(Target t, ToolGate.Read.Unreachable read) {
        return read.toolAbsent() || read.rejection().isBlank()
                ? words(t.person()).decisionUnavailable(t.decision().server(), t.decision().tool()) : read.rejection();
    }

    // 서버의 결과 글은 물은 쪽에 가지 않는다 — 이 사람의 권한으로 본 것이라 물은 사람은 볼 수 없는 것일 수 있다.
    private Opened decided(Target t, String text) {
        Ask ended = asks.decided(t.ask().id(), t.person(), text);
        if (ended == null) {
            return Opened.over(words(t.person()).decisionUnsure());
        }
        finish(t, ended);
        return Opened.over(null);
    }

    private Opened unsure(Target t) {
        Ask ended = asks.unsure(t.ask().id(), t.person());
        if (ended != null) {
            finish(t, ended);
        }
        return Opened.over(words(t.person()).decisionUnsure());
    }

    private void finish(Target t, Ask ended) {
        sessions.dropScreen(t.workflowId(), t.screenId());
        cards.settled(ended, t.person());
    }

    // ===== 받침 =====

    private static Map<String, Object> contentOf(Press press, JsonNode ticket) {
        List<String> fields = new ArrayList<>();
        ticket.path("f").forEach(f -> fields.add(f.asText()));
        Map<String, Object> content = press.approves() ? press.content() : Map.of();
        if (!fields.containsAll(content.keySet())) {
            throw new SessionService.Rejected("request.invalid", "content holds only the card's fields");
        }
        return content;
    }

    private static Map<String, Object> withApproval(JsonNode ticket, Map<String, Object> content) {
        Map<String, Object> all = new LinkedHashMap<>();
        ticket.path("a").fields().forEachRemaining(e ->
                all.put(e.getKey(), JsonMappers.DEFAULT.convertValue(e.getValue(), Object.class)));
        all.putAll(content);
        return all;
    }

    private static String answerText(Map<String, Object> content) {
        StringBuilder text = new StringBuilder(APPROVED);
        content.forEach((name, value) -> text.append('\n').append(name).append(": ").append(value));
        return text.length() <= MAX_ANSWER ? text.toString() : text.substring(0, MAX_ANSWER) + "…";
    }

    private void audit(Target t, AuditEntry.Action action, String callId) {
        sessions.auditAsk(t.sessionId(), t.workflowId(), t.person(), action, t.tool(), t.workflowId(), null, callId);
    }

    private SubSessionMessages words(String person) {
        return subSessions.messages(person);
    }

    private static String digest(String state) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((state == null ? "" : state).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
