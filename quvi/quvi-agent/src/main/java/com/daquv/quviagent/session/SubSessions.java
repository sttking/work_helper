package com.daquv.quviagent.session;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.ToolChoice;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.contract.SessionApi;
import com.daquv.quviagent.nativeapp.SessionPcNets;
import com.daquv.quviagent.runtime.loop.LoopTuning;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.AnswerBubbles;
import com.daquv.quviagent.store.MessageReactionStore;
import com.daquv.quviagent.store.MessageReactions;
import com.daquv.quviagent.store.SessionMergeBlocks;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.HandedCard;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.StoredEntry;
import com.daquv.quviagent.store.SessionStore.TurnStarter;
import com.daquv.quviagent.store.SessionWaitStore;
import com.daquv.quviagent.store.SessionWaitStore.Wait;
import com.daquv.quviagent.store.SubSessionStore;
import com.daquv.quviagent.store.SubSessionStore.Brief;
import com.daquv.quviagent.store.SubSessionStore.Link;
import com.daquv.quviagent.store.SubSessionStore.Turn;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.FileBody;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

import lombok.extern.slf4j.Slf4j;

/**
 * 기본 채팅이 다른 대화에 하는 일 — 서브 세션을 열고, 있는 대화에 말하고, 서브 세션의 질문에 답한다. 모두 그 사람의 이름과 권한으로 돈다.
 *
 * <p>불변식: 쓰기 확인을 결정하는 길이 여기 없다 — 확인은 사람만 누른다. 서브 세션은 기본 채팅이 아니므로 이 일을 하지 못한다.
 */
@Slf4j
final class SubSessions {

    static final int TITLE_MAX = 60;
    static final int BRIEF_MAX = 8_000;
    static final int SAID_MAX = 20_000;
    static final int FILES_MAX = 20;
    private static final int KNOWN_CHILDREN = 500;
    private static final int REQUEST_TURNS = 50;
    private static final int DOING_MAX = 120;
    private static final int ANSWERED_MAX = 50;

    /** 도구에 그대로 돌려줄 거절 — 글은 모델이 읽는다. */
    static final class Refused extends RuntimeException {
        private final String code;

        Refused(String code, String message) {
            super(message);
            this.code = code;
        }

        String code() {
            return code;
        }
    }

    /** @param pcNetwork 이 호출이 PC 경유 네트워크를 정하지 않았으면 null */
    record Opened(String sessionId, String title, List<String> files, PcNetwork pcNetwork) {
    }

    /**
     * @param joined    이미 도는 턴에 합류했다
     * @param pcNetwork 이 호출이 PC 경유 네트워크를 정하지 않았으면 null
     */
    record Sent(boolean joined, List<String> files, PcNetwork pcNetwork) {
    }

    /** @param appLinked 그 사람의 데스크톱 앱이 지금 연결돼 있다 — 켜 두고 기다릴 수 있으므로 켠 것과 따로다 */
    record PcNetwork(boolean on, boolean appLinked) {
    }

    /** 지울 수 있다고 본 대화 하나. @param untold 그 결과나 질문이 아직 이 기본 채팅에 전해지지 않았다 */
    record Doomed(String sessionId, String title, long lastActivity, boolean untold) {
    }

    /** 지우지 않는 대화 하나. @param title 그 사람에게 없는 대화면 null @param reason 모델이 읽는 글 */
    record Kept(String sessionId, String title, String reason) {
    }

    record Deletion(List<Doomed> doomed, List<Kept> kept) {
    }

    private record StartedTurn(String defaultChat, String workflowId) {
    }

    private final SessionService sessions;
    private final SessionStore store;
    private final SubSessionStore links;
    private final SessionWaitStore waits;
    private final SessionWorkspaceService files;
    private final LoopTuning.Source limits;
    private final SessionPcNets nets;
    private final SessionMergeBlocks mergeBlocks;
    private final Function<String, Map<String, String>> choicesOf;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    // 여기서 막 연 턴 — 턴의 줄은 첫 이벤트에서야 DB 에 서므로 그 사이의 것을 동시 한도가 놓치지 않게 센다.
    private final Map<String, StartedTurn> started = new ConcurrentHashMap<>();

    private final MessageReactionStore reactions;

    SubSessions(SessionService sessions, SessionStore store, SubSessionStore links, SessionWaitStore waits,
                SessionWorkspaceService files, LoopTuning.Source limits, SessionPcNets nets,
                SessionMergeBlocks mergeBlocks, MessageReactionStore reactions,
                Function<String, Map<String, String>> choicesOf) {
        this.reactions = reactions;
        this.sessions = sessions;
        this.store = store;
        this.links = links;
        this.waits = waits;
        this.files = files;
        this.limits = limits;
        this.nets = nets;
        this.mergeBlocks = mergeBlocks;
        this.choicesOf = choicesOf;
    }

    // ===== 기본 채팅 =====

    /** 그 사람의 기본 채팅이 켜져 있는가 — 고른 적이 없으면 켜진 것이고, 설정을 읽지 못하면 끈 것으로 본다. */
    boolean on(String person) {
        try {
            return person != null && choseOn(person);
        } catch (RuntimeException e) {
            log.warn("[default-chat] 켜고 끄는 설정을 읽지 못해 끈 것으로 본다: {}", e.toString());
            return false;
        }
    }

    /** {@link #on} 과 같되 설정을 읽지 못하면 던진다 — 껐다고 보고 되돌릴 수 없는 일을 하는 곳이 쓴다. */
    boolean choseOn(String person) {
        return "on".equals(choicesOf.apply(person)
                .getOrDefault(UserSettingService.DEFAULT_CHAT, UserSettingService.DEFAULT_DEFAULT_CHAT));
    }

    AskedByVoice byVoice() {
        return new AskedByVoice(store, links);
    }

    SubSessionMessages messages(String person) {
        String language = null;
        try {
            language = choicesOf.apply(person).get(UserSettingService.LANGUAGE);
        } catch (RuntimeException e) {
            log.warn("[default-chat] 화면 언어를 읽지 못해 한국어로 쓴다: {}", e.toString());
        }
        return SubSessionMessages.in(language);
    }

    /** 이 대화가 그 사람의 켜진 기본 채팅인가. */
    boolean isDefaultChat(String sessionId, String person) {
        return defaultChatOf(person).filter(sessionId::equals).isPresent();
    }

    /** 켠 사람의 기본 채팅 — 새로 열지 않는다. */
    Optional<String> defaultChatOf(String person) {
        return on(person) ? links.defaultChatOf(person) : Optional.empty();
    }

    /** 트리거가 연 대화이고, 그 사람에게 전할 말이 다른 대화인 기본 채팅에 서는가. */
    boolean tellsFromTrigger(String sessionId, String person) {
        return defaultChatOf(person).filter(id -> !id.equals(sessionId)).isPresent()
                && store.openedByTrigger(sessionId);
    }

    // ===== 기다리는 것 =====

    /** 그 사람이 그 대화들에서 등록해 아직 전해지지 않은 기다림, 대화마다. */
    Map<String, List<Wait>> waitsIn(Collection<String> sessionIds, String person) {
        return waits.openIn(sessionIds, person);
    }

    /** 그 사람의 카드가 서 있는 대화마다 그 카드의 글 — 질문이나 쓰기 확인이다. */
    Map<String, List<String>> cardsIn(String defaultChat, String person) {
        Map<String, List<String>> out = new HashMap<>();
        for (Handed h : handedCards(defaultChat, person)) {
            Entry.Node card = h.card().entry();
            out.computeIfAbsent(h.card().sessionId(), k -> new ArrayList<>()).add(card instanceof Entry.Question q
                    ? q.prompt() : card instanceof Entry.Confirmation c ? c.asked() : "");
        }
        return out;
    }

    /**
     * 이 기본 채팅이 맡긴 일이 끝난 것으로 적히지도, 무엇을 기다리지도 않고 멈춰 있는가 — 아무도 다시 깨우지 않는다.
     *
     * @param shown   {@link SessionService#shown} 을 거친 줄
     * @param waiting 등록한 기다림이나 사람을 기다리는 카드가 있다
     */
    boolean standsStill(String defaultChat, SessionInfo shown, Link link, boolean waiting) {
        return link != null && defaultChat.equals(link.parentSessionId()) && !link.finished() && !waiting
                && "idle".equals(shown.state())
                && store.limitStops().stream().noneMatch(s -> s.sessionId().equals(shown.id()));
    }

    /** 그 기다림들의 소식으로 서는 턴의 결과를 받을 기본 채팅 — 결과를 전하는 턴이 등록한 것이 하나라도 있을 때다. */
    Optional<String> reportTo(String sessionId, String person, List<Wait> told) {
        return told.stream().map(w -> links.reportsToAt(sessionId, w.createdAt()).orElse(null)).filter(Objects::nonNull)
                .filter(chat -> !chat.equals(sessionId) && isDefaultChat(chat, person)).findFirst();
    }

    void reportJoined(String defaultChat, String sessionId, String workflowId) {
        links.reportJoined(defaultChat, sessionId, workflowId);
    }

    /** 사람 없이 이어진 턴의 한도에 막혀 그 대화의 소식을 전하지 못한다고 기본 채팅에 알린다 — 기본 채팅의 말이 그 한도를 다시 연다. */
    void noticeHeld(String defaultChat, String sessionId) {
        store.latestTurn(sessionId).ifPresent(last -> links.noticeHeld(defaultChat, sessionId, last));
    }

    boolean held(String sessionId, String person) {
        return waits.open(sessionId, person).stream().anyMatch(w -> w.outcome() != null)
                && reportedToLimit(sessionId, person);
    }

    /** 그 대화의 마지막 턴이 어떻게 끝났는가. 턴이 없으면 {@code completed}. */
    String lastStatus(String sessionId, String person) {
        Turn last = links.lastTurns(List.of(sessionId), person).get(sessionId);
        return last == null ? "completed" : last.status();
    }

    /** 그 사람의 말이 그 대화에 왔다 — 그 사람이 정하기를 기다리던 것은 끝난다. 던지지 않는다. */
    void heard(String sessionId, String person) {
        try {
            waits.heard(sessionId, person);
        } catch (RuntimeException e) {
            log.warn("[wait] 대화 {} 에서 사람이 정하기를 기다리던 것을 거두지 못했다: {}", sessionId, e.toString());
        }
    }

    /**
     * @param about 무슨 일의 카드인가 — 맡긴 일 한 줄, 없으면 대화의 제목. 둘 다 없으면 null
     * @param asked 다른 사람의 에이전트가 물은 카드면 그 사정, 아니면 null. 이 카드는 사람만 답한다(SBS-I8)
     */
    record Handed(HandedCard card, String about, AskCards.AskedBy asked) {
    }

    /** 그 기본 채팅에 서는 다른 대화의 카드들. 그 사람의 켜 둔 기본 채팅이 아니면 없다. */
    List<Handed> handedCards(String sessionId, String person) {
        return isDefaultChat(sessionId, person) ? withAsks(named(store.handedCards(person, sessionId)),
                sessions.askedOf(person)) : List.of();
    }

    /** 그 대화의 입력창 위에 설 카드들, 먼저 기다리기 시작한 것부터 — 켜 둔 기본 채팅이면 다른 대화의 것까지다. */
    List<Handed> waitingCards(String sessionId, String person) {
        boolean home = isDefaultChat(sessionId, person);
        return withAsks(named(store.waitingCards(person, sessionId, home)), sessions.askedOf(person).stream()
                .filter(a -> home || a.card().sessionId().equals(sessionId)).toList());
    }

    /** 그 기본 채팅에 섰다가 사람이 답한 다른 대화의 카드들, 먼저 답한 것부터. 그 사람의 켜 둔 기본 채팅이 아니면 없다. */
    List<Handed> answeredCards(String sessionId, String person) {
        if (!isDefaultChat(sessionId, person)) {
            return List.of();
        }
        List<Handed> all = withAsks(named(store.handedCardsAnswered(person, sessionId, ANSWERED_MAX)),
                sessions.askAnswersOf(person, ANSWERED_MAX));
        return all.subList(Math.max(0, all.size() - ANSWERED_MAX), all.size());
    }

    private static List<Handed> withAsks(List<Handed> own, List<AskCards.Standing> asks) {
        if (asks.isEmpty()) {
            return own;
        }
        List<Handed> all = new ArrayList<>(own);
        asks.forEach(a -> all.add(new Handed(a.card(), a.card().title(), a.asked())));
        all.sort(Comparator.comparingLong(h -> h.card().at()));
        return all;
    }

    /** 그 기본 채팅의 도는 턴이 아직 모르는, 끝난 카드들. */
    List<Handed> handedCardsEnded(String defaultChat, String person, int limit) {
        return named(store.handedCardsEnded(person, defaultChat, sessions.runningTurn(defaultChat).orElse(null), limit));
    }

    private List<Handed> named(List<HandedCard> cards) {
        Map<String, Link> linkOf = links.links(cards.stream().map(HandedCard::sessionId).distinct().toList());
        return cards.stream().map(c -> {
            Link link = linkOf.get(c.sessionId());
            String about = link == null || link.task() == null || link.task().isBlank() ? c.title() : link.task();
            return new Handed(c, about == null || about.isBlank() ? null : about.strip(), null);
        }).toList();
    }

    Map<String, Link> links(List<String> sessionIds) {
        return links.links(sessionIds);
    }

    Optional<Brief> brief(String sessionId) {
        return links.brief(sessionId);
    }

    /**
     * 그 기본 채팅이 연 서브 세션 가운데 {@code person} 이 참가자인 것.
     *
     * @param search 제목이나 맡긴 일에 든 글. 없으면 null
     * @param limit  null 이면 모두 — 화면은 여기 없는 일의 카드를 세우지 못한다
     */
    SessionApi.SubSessionList list(String defaultChat, String person, String search, Integer limit) {
        String term = search == null ? "" : search.strip().toLowerCase(Locale.ROOT);
        Map<String, List<String>> delivered = links.deliveredIn(defaultChat);
        List<Link> children = links.childrenOf(defaultChat);
        List<String> ids = children.stream().map(Link::sessionId).toList();
        Map<String, SessionInfo> found = sessions.findAll(ids, person);
        Map<String, Turn> turns = links.lastTurns(ids, person);
        List<SessionApi.SubSession> items = new ArrayList<>();
        for (Link link : children) {
            SessionInfo there = found.get(link.sessionId());
            if (there == null || !(Objects.toString(there.title(), "") + "\n" + link.task()).toLowerCase(Locale.ROOT).contains(term)) {
                continue;
            }
            if (limit != null && items.size() == limit) {
                return new SessionApi.SubSessionList(items, true);
            }
            Doing now = doing(there, turns.get(there.id()), person);
            items.add(new SessionApi.SubSession(there.id(), there.title(), link.task(), there.state(), there.startedAt(), there.updatedAt(),
                    there.unread(), link.openedByWorkflowId(), now.doing(), now.status(), now.startedAt(), now.endedAt(),
                    delivered.getOrDefault(there.id(), List.of())));
        }
        return new SessionApi.SubSessionList(items, false);
    }

    /** 대화의 가장 나중 턴 — 목록 줄의 둘째 줄. 턴이 없으면 모든 칸이 null 이다. {@code doing} 은 도는 중에만 있다. */
    record Doing(String status, Long startedAt, Long endedAt, String doing) {
    }

    Map<String, Doing> doing(List<SessionInfo> rows, String person) {
        Map<String, Turn> turns = links.lastTurns(rows.stream().map(SessionInfo::id).toList(), person);
        return rows.stream().collect(Collectors.toMap(SessionInfo::id, r -> doing(r, turns.get(r.id()), person),
                (a, b) -> a));
    }

    private Doing doing(SessionInfo there, Turn last, String person) {
        if (last == null) {
            return new Doing(null, null, null, null);
        }
        return new Doing(last.status(), epochMs(last.startedAt()), epochMs(last.endedAt()),
                "running".equals(last.status()) ? TurnTexts.line(TurnTexts.doing(
                        store.turnNow(there.id(), last.workflowId(), person)), DOING_MAX) : null);
    }

    private static Long epochMs(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    /**
     * 켠 사람의 기본 채팅 — 없거나 지워졌거나 더는 말할 수 없는 Universe 에 섰으면 새로 연다.
     *
     * @return 켜지 않았거나 열 수 없으면 빈 값
     */
    Optional<String> ensureDefaultChat(String person, String personName) {
        if (!on(person)) {
            return Optional.empty();
        }
        String known = links.defaultChatOf(person).orElse(null);
        if (known != null && usable(known, person)) {
            return Optional.of(known);
        }
        synchronized (lockOf("person:" + person)) {
            known = links.defaultChatOf(person).orElse(null);
            if (known != null && usable(known, person)) {
                return Optional.of(known);
            }
            try {
                String fresh = sessions.create(person, personName, null, null, null, null).id();
                sessions.rename(fresh, person, Words.in(choicesOf.apply(person).get(UserSettingService.LANGUAGE), "chat.default"));
                if (!links.claimDefaultChat(person, known, fresh)) {
                    // 다른 인스턴스가 먼저 정했다.
                    sessions.delete(fresh, person);
                    return links.defaultChatOf(person);
                }
                return Optional.of(fresh);
            } catch (RuntimeException e) {
                // 목록을 읽는 길에서 불린다 — 기본 채팅이 서지 못해도 목록은 나가고, 다음에 읽을 때 다시 연다.
                log.warn("[default-chat] 기본 채팅을 열지 못했다: {}", e.toString());
                return Optional.empty();
            }
        }
    }

    boolean usable(String sessionId, String person) {
        if (sessions.find(sessionId, person).isEmpty()) {
            return false;
        }
        Long universe = sessions.universe(sessionId);
        return universe == null || sessions.universesOf(person).contains(universe);
    }

    private Object lockOf(String key) {
        return locks.computeIfAbsent(key, k -> new Object());
    }

    // ===== 열기 =====

    /**
     * @param request     사람이 친 말에 그대로 든 글. null 이면 그 턴의 사람의 말 전체다
     * @param given       기본 채팅의 작업 공간에서 넘길 파일
     * @param tools       서브 세션이 쓸 도구. null 이면 좁히지 않는다
     * @param openAnother 같은 일을 맡긴 세션이 있어도 연다
     * @param pcNetwork   그 세션의 PC 경유 네트워크. null 이면 끈 채로 연다
     */
    Opened open(String defaultChat, String person, String turnId, String title, String task, String request, String goal,
                String constraints, String context, String scope, List<String> given, Set<String> tools,
                boolean openAnother, Boolean pcNetwork) {
        return open(defaultChat, person, turnId, title, task, request, goal, constraints, context, scope, null, given, tools,
                openAnother, pcNetwork, SessionService.Named.NONE);
    }

    /**
     * @param tell  생기면 알려 달라고 사람이 한 말. 없으면 null
     * @param asked 그 세션을 돌릴 오케스트레이터·모델·effort 지명. 비운 칸은 기본 채팅의 것이다
     */
    Opened open(String defaultChat, String person, String turnId, String title, String task, String request, String goal,
                String constraints, String context, String scope, String tell, List<String> given,
                Set<String> tools, boolean openAnother, Boolean pcNetwork, SessionService.Named asked) {
        String opener = turnOf(defaultChat, turnId);
        Told brief = brief(defaultChat, person, opener, request, goal, constraints, context, scope,
                tellOf(defaultChat, person, tell));
        Map<String, Path> handed = handed(defaultChat, person, given);
        synchronized (lockOf(defaultChat)) {
            if (!openAnother) {
                refuseSameWork(defaultChat, person, title, task);
            }
            refuseOverLimit(defaultChat);
            String id;
            try {
                id = sessions.createBeside(person, defaultChat, ToolChoice.of(tools), asked).id();
            } catch (SessionService.Rejected e) {
                throw refused(e);
            }
            try {
                // 첫 말보다 먼저 — 차단된 대화가 연 대화는 첫 턴부터 차단돼 있다.
                if (mergeBlocks.isOn(defaultChat)) {
                    mergeBlocks.set(id, true);
                }
                links.assign(id, defaultChat, opener, task, brief.shown(), tools);
                sessions.rename(id, person, title);
                List<String> placed = place(person, id, handed);
                PcNetwork network = network(person, id, pcNetwork);
                sayTo(defaultChat, person, id, messages(person).brief(brief.toSession(), placed), placed);
                return new Opened(id, title, placed, network);
            } catch (RuntimeException e) {
                forget(id, person);
                throw e instanceof SessionService.Rejected r ? refused(r) : e;
            }
        }
    }

    // 턴이 서지 못한 빈 대화는 그 사람의 목록에 남기지 않는다.
    private void forget(String sessionId, String person) {
        try {
            sessions.delete(sessionId, person);
        } catch (RuntimeException e) {
            log.warn("[default-chat] 턴이 서지 못한 서브 세션을 거두지 못했다: sessionId={}: {}", sessionId, e.toString());
        }
    }

    // 오케스트레이터의 턴은 도구를 부른 순간 아직 id 를 모를 수 있다 — 그때는 저장소의 마지막 턴이 그 턴이다.
    private String turnOf(String sessionId, String workflowId) {
        return links.turn(workflowId).isPresent() ? workflowId : store.latestTurn(sessionId).orElse(workflowId);
    }

    private Told brief(String defaultChat, String person, String opener, String request, String goal, String constraints,
                        String context, String scope, String tell) {
        List<Entry.UserMessage> words = wordsOf(defaultChat, person, opener);
        if (request == null) {
            if (words.isEmpty()) {
                throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "The person has said nothing in this conversation, so "
                        + "there is no request to hand over.");
            }
            return new Told(new Brief(joined(words, w -> String.join("\n", OwnWords.shown(w, answered(defaultChat, person)))),
                    attached(words), goal, constraints, context, scope, tell), joined(words, Entry.UserMessage::whole));
        }
        Entry.UserMessage source = saidWith(defaultChat, person, request);
        if (source == null) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "request must be words the person typed in this conversation, "
                    + "copied exactly, without the question they answered or what the voice did or said. "
                    + "Leave it out to use the message this turn answers, and put your own wording in goal.");
        }
        return new Told(new Brief(request.strip(), attached(List.of(source)), goal, constraints, context, scope, tell),
                request.strip());
    }

    private static String joined(List<Entry.UserMessage> words, Function<Entry.UserMessage, String> of) {
        return words.stream().map(of).collect(Collectors.joining("\n\n"));
    }

    /**
     * @param shown 작업 화면이 보이는 글
     * @param whole 세션의 에이전트가 받는 요청 — 보이스로 한 부탁이면 함께 간 것까지, 열린 질문의 답이면 그 질문까지
     */
    private record Told(Brief shown, String whole) {

        Brief toSession() {
            return new Brief(whole, shown.requestFiles(), shown.goal(), shown.constraints(), shown.context(), shown.scope(),
                    shown.tell());
        }
    }

    // 소식에 실려 조용히 끝내지 못하게 하는 말이라 사람이 한 말이어야 한다.
    private String tellOf(String defaultChat, String person, String tell) {
        if (tell != null && saidWith(defaultChat, person, tell) == null) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "tell must be words the person typed in this conversation, "
                    + "copied exactly, without the question they answered or what the voice did or said. "
                    + "Put what the session must know to understand them in goal, context or text.");
        }
        return tell == null ? null : tell.strip();
    }

    /** 그 대화의 일에서 생기면 알려 달라고 사람이 한 말. 없으면 null. */
    String tell(String sessionId) {
        return links.tell(sessionId);
    }

    // 이 턴에 사람이 한 말 — 소식이 연 턴에는 사람의 말이 없으므로 그 앞의 사람의 턴으로 간다.
    private List<Entry.UserMessage> wordsOf(String defaultChat, String person, String opener) {
        Integer before = links.turn(opener).map(t -> t.no() + 1).orElse(null);
        for (Turn turn : links.turns(defaultChat, before, REQUEST_TURNS)) {
            List<Entry.UserMessage> words = personWords(turn, store.turnEntries(defaultChat, turn.workflowId(), person));
            if (!words.isEmpty()) {
                return words;
            }
        }
        return List.of();
    }

    private Entry.UserMessage saidWith(String defaultChat, String person, String request) {
        String wanted = flat(request);
        for (Turn turn : links.turns(defaultChat, null, REQUEST_TURNS)) {
            for (Entry.UserMessage said : personWords(turn, store.turnEntries(defaultChat, turn.workflowId(), person))) {
                // 답한 질문들은 대화 전체에서 읽으므로 맞을 수 있는 말에만 읽는다.
                if (flat(said.whole()).contains(wanted) && OwnWords.all(said, answered(defaultChat, person)).stream()
                        .anyMatch(w -> flat(w).contains(wanted))) {
                    return said;
                }
            }
        }
        return null;
    }

    private Supplier<List<Entry.Question>> answered(String defaultChat, String person) {
        return () -> store.answeredQuestions(defaultChat, person);
    }

    /** 기본 채팅의 턴에서 사람이 친 말만 — 소식을 실은 말은 뺀다. */
    static List<Entry.UserMessage> personWords(Turn turn, List<StoredEntry> entries) {
        List<Entry.UserMessage> words = new ArrayList<>(TurnTexts.joined(entries));
        Entry.UserMessage opening = TurnTexts.question(entries);
        if (opening != null && turn.startedBy() == null) {
            words.add(0, opening);
        }
        words.removeIf(w -> w.text().contains(SubSessionMessages.DATA_OPEN));
        return words;
    }

    /**
     * 마지막 사람의 말 뒤로 소식이 연 턴이 한도만큼 이어졌는가 — 서브 세션의 소식과 기다리던 일의 소식을 함께 세고,
     * 그런 턴이 끊겨 이어 선 것도 센다.
     */
    boolean reportedToLimit(String sessionId, String person) {
        int limit = limits.current().reportTurnsInARow();
        List<Turn> last = links.turns(sessionId, null, limit);
        if (last.size() < limit) {
            return false;
        }
        return last.stream().allMatch(t -> (SubSessionStore.STARTED_BY_REPORT.equals(t.startedBy())
                || SubSessionStore.STARTED_BY_RESTART.equals(t.startedBy()))
                && personWords(t, store.turnEntries(sessionId, t.workflowId(), person)).isEmpty());
    }

    private static List<String> attached(List<Entry.UserMessage> words) {
        return words.stream().flatMap(w -> w.attachments().stream()).map(Entry.Attached::name).distinct().toList();
    }

    private static String flat(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }

    private void refuseSameWork(String defaultChat, String person, String title, String task) {
        String sameTitle = flat(title).toLowerCase(Locale.ROOT);
        String sameTask = flat(task).toLowerCase(Locale.ROOT);
        for (Link link : links.childrenOf(defaultChat, KNOWN_CHILDREN)) {
            SessionInfo there = sessions.find(link.sessionId(), person).orElse(null);
            if (there == null) {
                continue;
            }
            if (sameTask.equals(flat(link.task()).toLowerCase(Locale.ROOT))
                    || there.title() != null && sameTitle.equals(flat(there.title()).toLowerCase(Locale.ROOT))) {
                throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "This work is already handed over: session '"
                        + link.sessionId() + "' (\"" + there.title() + "\", " + (link.finished() ? "finished" : there.state())
                        + "). Tell the person about it, or go on there with operation 'say', which also brings a finished "
                        + "one back to their list. Only when the person wants a separate session, open it "
                        + "with openAnother true.");
            }
        }
    }

    // ===== 한도 =====

    private void refuseOverLimit(String defaultChat) {
        refuseOverLimit(defaultChat, null);
    }

    /** @param stopping 곧 멈출 턴이 도는 세션 — 세지 않는다. 없으면 null */
    private void refuseOverLimit(String defaultChat, String stopping) {
        int limit = limits.current().subSessionsAtOnce();
        // 상한이 없어도 센다 — 세면서 끝난 턴을 started 에서 거둔다.
        Set<String> others = running(defaultChat);
        others.remove(stopping);
        int running = others.size();
        if (limit > 0 && running >= limit) {
            throw new Refused(ToolResponse.BUDGET_EXHAUSTED, "The limit of " + limit + " sessions running at once for the "
                    + "default chat is reached (" + running + " running), so nothing was started. Tell the person it waits; "
                    + "when one ends, its result opens a turn here — hand this over then.");
        }
    }

    private Set<String> running(String defaultChat) {
        Set<String> running = new LinkedHashSet<>(links.runningFor(defaultChat));
        started.entrySet().removeIf(e -> !sessions.turnRunning(e.getKey())
                || links.turn(e.getValue().workflowId()).filter(t -> !"running".equals(t.status())).isPresent());
        started.forEach((sessionId, turn) -> {
            if (turn.defaultChat().equals(defaultChat)) {
                running.add(sessionId);
            }
        });
        return running;
    }

    // ===== 말하기 =====

    /**
     * 대화의 모델·effort 를 바꾼다 — 비운 칸은 지금 값, {@code default} 는 고른 것 없음. 기본 채팅 자신이면 다음 턴부터다.
     */
    SessionService.Named set(String defaultChat, String person, String sessionId, String model, String effort) {
        try {
            return sessions.setChoice(sessionId, person, model, effort, sessionId.equals(defaultChat));
        } catch (SessionService.Rejected e) {
            throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "Not changed: " + e.getMessage() + ".");
        }
    }

    Sent say(String defaultChat, String person, String sessionId, String text, List<String> given, Boolean pcNetwork) {
        return say(defaultChat, person, sessionId, text, given, pcNetwork, null, false);
    }

    /**
     * @param pcNetwork   그 세션의 PC 경유 네트워크. null 이면 그대로 둔다
     * @param tell        생기면 알려 달라고 사람이 한 말 — 있던 것에 더한다. 없으면 null
     * @param tellInstead 있던 것을 버리고 {@code tell} 만 남긴다. {@code tell} 이 없으면 아무것도 남지 않는다
     */
    Sent say(String defaultChat, String person, String sessionId, String text, List<String> given, Boolean pcNetwork,
             String tell, boolean tellInstead) {
        SessionInfo there = mayTell(defaultChat, person, sessionId);
        String asked = tellOf(defaultChat, person, tell);
        if ("asking".equals(there.state())) {
            throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "Session '" + sessionId + "' is waiting for an answer or a "
                    + "write confirmation. Answer its question with operation 'answer', or let the person act in that session; "
                    + "a write confirmation is only the person's.");
        }
        refuseAroundMergeBlock(defaultChat, sessionId);
        Map<String, Path> handed = handed(defaultChat, person, given);
        synchronized (lockOf(defaultChat)) {
            if (!sessions.turnRunning(sessionId)) {
                refuseOverLimit(defaultChat);
            }
            String toldBefore = links.tell(sessionId);
            String tellNow = tellInstead ? asked : added(toldBefore, asked);
            boolean tellChanges = !Objects.equals(toldBefore, tellNow);
            List<String> placed = place(person, sessionId, handed);
            boolean before = nets.isOn(sessionId);
            // 말보다 먼저 — 그 말로 서는 턴의 첫 연결부터 듣는다.
            PcNetwork network = network(person, sessionId, pcNetwork);
            try {
                // 말보다 먼저 — 그 말로 서는 턴의 지침부터 싣는다. 도는 턴의 지침은 이미 섰으므로 말에도 싣는다.
                if (tellChanges) {
                    links.setTell(sessionId, tellNow);
                }
                SubSessionMessages words = messages(person);
                boolean joined = sayTo(defaultChat, person, sessionId, words.said(tellChanges
                        ? words.withTell(text, tellNow) : text, placed), placed);
                if (joined && !placed.isEmpty()) {
                    // 새 턴은 서기 전에 스스로 가져간다 — 도는 턴에는 지금 넣어 준다.
                    sessions.executor().prepareOrchestrator(there.ownerId(), sessionId);
                }
                return new Sent(joined, placed, network);
            } catch (RuntimeException e) {
                // 말이 가지 않았으면 이 호출은 아무것도 바꾸지 않은 것이다.
                if (pcNetwork != null) {
                    nets.set(sessionId, before);
                }
                if (tellChanges) {
                    links.setTell(sessionId, toldBefore);
                }
                throw e instanceof SessionService.Rejected r ? refused(r) : e;
            }
        }
    }

    private static String added(String before, String more) {
        if (before == null || more == null) {
            return more == null ? before : more;
        }
        if (flat(before).contains(flat(more))) {
            return before;
        }
        String both = before + "\n" + more;
        if (both.length() > BRIEF_MAX) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "What is kept to tell the person would be longer than "
                    + BRIEF_MAX + " characters. Use tellInstead true with the part that still holds.");
        }
        return both;
    }

    /** 걷어내고 다시 물을 질문. @param lastWords 그때 그 세션의 마지막 턴과 그 턴의 마지막 말 */
    record Again(String sessionId, String title, String entryId, String question, String lastWords) {
    }

    /** {@code workflowId} 의 턴을 연 질문을 고쳐 다시 물을 수 있는지 본다 — 아무것도 바꾸지 않는다. */
    Again again(String defaultChat, String person, String sessionId, String workflowId) {
        SessionInfo there = mayTell(defaultChat, person, sessionId);
        refuseAroundMergeBlock(defaultChat, sessionId);
        if (!sessions.canRetract(sessionId)) {
            throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "What runs session '" + sessionId + "' keeps the "
                    + "conversation itself, so a question cannot be taken back. Send the corrected words with say.");
        }
        Entry.UserMessage question = TurnTexts.question(store.turnEntries(sessionId, workflowId, person));
        if (question == null) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "Session '" + sessionId + "' has no question with workflowId '"
                    + workflowId + "'. Take it from ReadSessions.");
        }
        return new Again(sessionId, there.title(), question.id(), question.text(),
                lastWords(sessionId, person));
    }

    /** 그 질문부터 아래를 걷어내고 {@code text} 를 새로 묻는다. */
    void askAgain(String defaultChat, String person, Again again, String text) {
        String sessionId = again.sessionId();
        synchronized (lockOf(defaultChat)) {
            SessionInfo there = mayTell(defaultChat, person, sessionId);
            refuseAroundMergeBlock(defaultChat, sessionId);
            // 카드를 기다리는 동안 이어진 대화는 사람이 걷어내기로 한 것이 아니다 — 도는 턴에 보탠 말도 그렇다.
            if (sessions.hasUntakenWords(sessionId) || !Objects.equals(again.lastWords(), lastWords(sessionId, person))) {
                throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "Nothing was taken back: the session went on while the "
                        + "card waited. Read it again first.");
            }
            // 걷어낸 뒤에 거절되면 고친 질문만 사라진다 — 새 질문이 거절될 까닭을 먼저 본다.
            if (!"idle".equals(there.state()) && !sessions.turnRunning(sessionId)) {
                throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "Nothing was taken back: the session is running on "
                        + "another server or its answer is just ending. Try again when it ends.");
            }
            refuseOverLimit(defaultChat, sessionId);
            try {
                sessions.retract(sessionId, person, again.entryId());
            } catch (SessionService.Rejected e) {
                throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "Nothing was taken back: " + e.getMessage() + ".");
            }
            try {
                if (!sessions.awaitIdle(sessionId, person)) {
                    throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "The answer in progress has not stopped yet.");
                }
                say(defaultChat, person, sessionId, text, List.of(), null);
            } catch (Refused e) {
                throw new Refused(e.code(), "The question was taken back, but the new one was not sent: " + e.getMessage()
                        + " Send it with say; do not take anything back again.");
            }
        }
    }

    private String lastWords(String sessionId, String person) {
        return links.turns(sessionId, null, 1).stream().findFirst().map(turn -> turn.workflowId() + "/"
                + store.turnEntries(sessionId, turn.workflowId(), person).stream().map(StoredEntry::entry)
                        .filter(Entry.UserMessage.class::isInstance).map(e -> ((Entry.UserMessage) e).id())
                        .reduce((first, last) -> last).orElse("")).orElse(null);
    }

    // 차단된 대화의 말이 차단되지 않은 대화에서 실행되면 차단이 없는 것과 같다.
    private void refuseAroundMergeBlock(String defaultChat, String sessionId) {
        if (mergeBlocks.isOn(defaultChat) && !mergeBlocks.isOn(sessionId)) {
            throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "The merge block is on in this conversation and off in "
                    + "session '" + sessionId + "', so nothing was said there. Tell the person: they speak in that session "
                    + "themselves, turn the block on there, or turn it off here.");
        }
    }

    // 부르는 쪽이 이미 그 사람 혼자의 세션인지 보았다 — 빌려주는 PC 는 세션을 만든 사람의 것이다.
    private PcNetwork network(String person, String sessionId, Boolean on) {
        if (on == null) {
            return null;
        }
        nets.set(sessionId, on);
        return new PcNetwork(on, nets.appLinked(person));
    }

    /** 그 세션에 PC 경유 네트워크가 켜져 있는가. */
    boolean pcNetworkOn(String sessionId) {
        return nets.isOn(sessionId);
    }

    private boolean sayTo(String defaultChat, String person, String sessionId, String text, List<String> attachments) {
        store.stampNextStarter(sessionId, new TurnStarter(SubSessionStore.STARTED_BY_DEFAULT_CHAT, defaultChat));
        SessionService.Said said;
        try {
            said = sessions.sayAsAgent(sessionId, person, text, attachments);
        } catch (RuntimeException e) {
            store.stampNextStarter(sessionId, null);
            throw e;
        }
        heard(sessionId, person);
        if ("joined".equals(said.mode())) {
            // 표시는 도는 턴의 것이 아니다 — 다음 턴에 남으면 안 된다.
            store.stampNextStarter(sessionId, null);
            links.reportJoined(defaultChat, sessionId, said.workflowId());
            return true;
        }
        started.put(sessionId, new StartedTurn(defaultChat, said.workflowId()));
        return false;
    }

    /**
     * 기본 채팅의 턴 {@code workflowId} 가 그 대화에 말을 보냈다. 사람의 말이 연 턴이면 그 사람은 여기 전해진 답을 보고 시킨 것이므로 거기까지
     * 읽은 것으로 한다 — 전하지 않은 답은 읽지 않은 채 남는다. 던지지 않는다: 말은 이미 갔다.
     */
    void seen(String defaultChat, String person, String sessionId, String workflowId) {
        try {
            if (!links.openedByPerson(workflowId)) {
                return;
            }
            sessions.find(sessionId, person).filter(SessionInfo::unread)
                    .flatMap(there -> links.toldUpTo(defaultChat, sessionId, person, there.readAt()))
                    .ifPresent(at -> store.markRead(sessionId, person, at));
        } catch (RuntimeException e) {
            log.warn("[default-chat] 말을 보낸 대화 {} 의 읽음 표시를 올리지 못했다: {}", sessionId, e.toString());
        }
    }

    private SessionInfo mayTell(String defaultChat, String person, String sessionId) {
        SessionInfo there = sessions.find(sessionId, person).orElseThrow(() -> notFound(sessionId));
        if (sessionId.equals(defaultChat)) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "That is this conversation. Answer here instead.");
        }
        long people = store.members(sessionId).stream().filter(SessionStore.Member::isPerson).count();
        if (people > 1 || !person.equals(there.ownerId())) {
            throw new Refused(ToolResponse.NOT_AUTHORIZED, "Other people are in session '" + sessionId + "', and they would "
                    + "read these words as the person's own. The person speaks there themselves.");
        }
        return there;
    }

    static Refused notFound(String sessionId) {
        return new Refused(ToolResponse.INVALID_ARGUMENT, "No session this person may read has sessionId '" + sessionId
                + "'. Take it from ReadSessions.");
    }

    // ===== 지우기 =====

    /** 부른 대화들을 지울 것과 남길 것으로 가른다 — 아무것도 바꾸지 않는다. */
    Deletion deletable(String defaultChat, String person, List<String> sessionIds) {
        Set<String> limited = store.limitStops().stream().map(SessionStore.LimitStop::sessionId)
                .collect(Collectors.toSet());
        Set<String> untold = links.waitingFor(defaultChat).stream().map(SubSessionStore.Report::sessionId)
                .collect(Collectors.toSet());
        List<Doomed> doomed = new ArrayList<>();
        List<Kept> kept = new ArrayList<>();
        for (String id : new LinkedHashSet<>(sessionIds)) {
            SessionInfo there = sessions.find(id, person).orElse(null);
            if (there == null || there.room()) {
                kept.add(new Kept(id, null, "No session this person may read has this id."));
                continue;
            }
            String reason = null;
            if (id.equals(defaultChat)) {
                reason = "It is this conversation, the default chat.";
            } else if (!person.equals(there.ownerId())
                    || store.members(id).stream().filter(SessionStore.Member::isPerson).count() > 1) {
                reason = "Other people are in it or someone else made it. The person leaves it on their screen.";
            } else if ("asking".equals(there.state())) {
                reason = "It is waiting for the person's answer or write confirmation.";
            } else if (!"idle".equals(there.state()) || sessions.turnRunning(id)) {
                reason = "It is running.";
            } else if (limited.contains(id)) {
                reason = "It stopped at an account's limit and will go on by itself.";
            }
            if (reason == null) {
                doomed.add(new Doomed(id, there.title(), there.updatedAt(), untold.contains(id)));
            } else {
                kept.add(new Kept(id, there.title(), reason));
            }
        }
        return new Deletion(doomed, kept);
    }

    /**
     * 사람이 카드에서 확인한 대화들을 화면의 삭제와 같은 길로 지운다. 카드를 기다리는 동안 달라질 수 있어 하나씩 다시 가른다.
     *
     * @return {@code doomed} 는 지운 것
     */
    Deletion delete(String defaultChat, String person, List<String> confirmed) {
        List<Doomed> deleted = new ArrayList<>();
        List<Kept> kept = new ArrayList<>();
        for (String id : confirmed) {
            Deletion now = deletable(defaultChat, person, List.of(id));
            kept.addAll(now.kept());
            for (Doomed one : now.doomed()) {
                try {
                    sessions.delete(id, person);
                    deleted.add(one);
                } catch (RuntimeException e) {
                    log.warn("[default-chat] 대화를 지우지 못했다: sessionId={}: {}", id, e.toString());
                    kept.add(new Kept(id, one.title(), "It could not be deleted."));
                }
            }
        }
        return new Deletion(deleted, kept);
    }

    // ===== 끝내기 =====

    /** 끝내기 전에 살피는 턴 — 읽지 않은 것이 이보다 많으면 앞의 것은 그 세션에서 읽는다. */
    private static final int UNREAD_TURNS = 20;
    private static final String UNTOLD = "Its result or question has not been told here yet. It comes here as a message; "
            + "finish the session once you have told the person.";

    /** 끝낸 것과 그대로 둔 것. */
    record Finishing(List<Finished> finished, List<Kept> kept) {
    }

    record Finished(String sessionId, String title) {
    }

    /** 이 기본 채팅이 연 대화 가운데 다 된 것을 목록에서 뺀다 — 되돌릴 수 있어 묻지 않는다. 하나씩 가른다. */
    Finishing finish(String defaultChat, String person, List<String> sessionIds) {
        List<Finished> finished = new ArrayList<>();
        List<Kept> kept = new ArrayList<>();
        Map<String, Link> linkOf = links.links(sessionIds);
        for (String id : new LinkedHashSet<>(sessionIds)) {
            // 지울 수 없는 까닭은 끝낼 수 없는 까닭이기도 하다.
            Deletion now = deletable(defaultChat, person, List.of(id));
            kept.addAll(now.kept());
            for (Doomed one : now.doomed()) {
                String reason = whyNotFinished(defaultChat, person, one, linkOf.get(id));
                if (reason == null) {
                    reason = sessions.finish(id, person) ? null : "Something in it is still running.";
                }
                if (reason == null) {
                    finished.add(new Finished(id, one.title()));
                } else {
                    kept.add(new Kept(id, one.title(), reason));
                }
            }
        }
        return new Finishing(finished, kept);
    }

    private String whyNotFinished(String defaultChat, String person, Doomed one, Link link) {
        if (link == null || !defaultChat.equals(link.parentSessionId())) {
            return "This default chat did not open it.";
        }
        if (link.finished()) {
            return "It is finished already.";
        }
        if (links.untold(one.sessionId(), defaultChat)) {
            return UNTOLD;
        }
        if (waits.anyOpen(one.sessionId())) {
            return "It waits for something outside (WaitFor).";
        }
        SessionInfo there = sessions.find(one.sessionId(), person).orElse(null);
        if (there == null) {
            return "No session this person may read has this id.";
        }
        if (there.pinned()) {
            return "The person pinned it.";
        }
        return tellOwnAnswers(defaultChat, person, there) ? UNTOLD : null;
    }

    /**
     * 맡기지 않은 턴의 답 가운데 사람이 보지도 않았고 여기 전해지지도 않은 것을 줄에 세운다 — 그런 턴의 결과는 스스로 오지 않는다.
     *
     * @return 아직 전해지지 않은 답이 있으면 true
     */
    private boolean tellOwnAnswers(String defaultChat, String person, SessionInfo there) {
        if (!there.unread()) {
            return false;
        }
        boolean untold = false;
        List<Turn> unread = links.turns(there.id(), null, UNREAD_TURNS).stream().filter(t -> t.endedAt() != null
                && "completed".equals(t.status()) && (there.readAt() == null || epochMs(t.endedAt()) > there.readAt()))
                .toList();
        // 먼저 한 답이 먼저 전해진다.
        for (int i = unread.size() - 1; i >= 0; i--) {
            String workflowId = unread.get(i).workflowId();
            if (TurnTexts.answer(store.turnEntries(there.id(), workflowId, person)) != null) {
                untold |= links.tellAnswer(defaultChat, there.id(), workflowId);
            }
        }
        return untold;
    }

    // ===== 질문에 답하기 =====

    /** @param answers 질문마다 답 하나, 질문 차례대로 */
    void answer(String defaultChat, String person, String sessionId, String questionId, List<String> answers) {
        mayTell(defaultChat, person, sessionId);
        refuseAroundMergeBlock(defaultChat, sessionId);
        Entry.Question question = answerable(defaultChat, person, sessionId).stream()
                .filter(q -> q.id().equals(questionId)).findFirst().orElseThrow(() -> new Refused(ToolResponse.INVALID_ARGUMENT, "Session '" + sessionId + "' is not waiting on "
                        + "a question with questionId '" + questionId + "' that the default chat may answer — it was answered "
                        + "already, or it is a write confirmation or a question of work you did not hand over, which only "
                        + "the person answers, on its card."));
        if (answers.size() != question.questions().size()) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "answers must hold one answer for each of the "
                    + question.questions().size() + " questions, in order.");
        }
        List<Answer.Part> parts = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < answers.size(); i++) {
            UserQuestion asked = question.questions().get(i);
            String words = answers.get(i).strip();
            boolean offered = asked.options().stream().anyMatch(o -> words.equals(o.label()));
            parts.add(offered ? new Answer.Part(List.of(words), null) : new Answer.Part(List.of(), words));
            lines.add(answers.size() == 1 ? words : (asked.header() == null || asked.header().isBlank() ? asked.question()
                    : asked.header()) + ": " + words);
        }
        try {
            sessions.answer(sessionId, person, questionId, Answer.ofCard(messages(person).answered(String.join("\n", lines)),
                    parts));
        } catch (SessionService.Rejected e) {
            throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "The question could not be answered from here. The person "
                    + "answers it in session '" + sessionId + "'.");
        }
    }

    /** {@link #answerable} 가운데 가장 나중 것. */
    Optional<Entry.Question> waitingQuestion(String defaultChat, String person, String sessionId) {
        return answerable(defaultChat, person, sessionId).stream().reduce((first, last) -> last);
    }

    /**
     * 기본 채팅이 시킨 턴이 물어 아직 답을 받지 못한 질문 — 기다리지 않고 물은 것은 턴이 끝났어도 들고, 지금 턴이 기다리는 것이 끝에 선다.
     * 쓰기 확인과, 바깥 서버가 물은 것(고를 것이 구조로 오지 않는 것)은 아니다.
     */
    private List<Entry.Question> answerable(String defaultChat, String person, String sessionId) {
        SessionInfo there = sessions.find(sessionId, person).orElse(null);
        if (there == null) {
            return List.of();
        }
        List<Entry.Question> found = new ArrayList<>(store.openQuestions(sessionId, person).stream()
                .filter(q -> links.reportsTo(q.workflowId()).filter(defaultChat::equals).isPresent())
                .map(SessionStore.OpenQuestion::question).toList());
        waitedOn(defaultChat, person, there).ifPresent(found::add);
        return found;
    }

    private Optional<Entry.Question> waitedOn(String defaultChat, String person, SessionInfo there) {
        String sessionId = there.id();
        if (!"asking".equals(there.state())) {
            return Optional.empty();
        }
        Turn turn = links.turns(sessionId, null, 1).stream().findFirst().orElse(null);
        if (turn == null || !"running".equals(turn.status())
                || links.reportsTo(turn.workflowId()).filter(defaultChat::equals).isEmpty()) {
            return Optional.empty();
        }
        return store.turnEntries(sessionId, turn.workflowId(), person).stream().filter(e -> !e.completed())
                .map(StoredEntry::entry).filter(Entry.Question.class::isInstance).map(Entry.Question.class::cast)
                .filter(q -> q.answer() == null && !q.questions().isEmpty()).reduce((first, last) -> last);
    }

    // ===== 파일 =====

    private Map<String, Path> handed(String defaultChat, String person, List<String> given) {
        Map<String, Path> found = new LinkedHashMap<>();
        if (given.isEmpty()) {
            return found;
        }
        SessionInfo here = sessions.find(defaultChat, person).orElseThrow(() -> notFound(defaultChat));
        if (!sessions.hasWorkspace() || !person.equals(here.ownerId())) {
            throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "This conversation has no files to hand over.");
        }
        for (String name : given) {
            found.put(name, files.resolve(person, defaultChat, name.strip()).orElseThrow(() -> new Refused(
                    ToolResponse.FILE_NOT_FOUND, "'" + name + "' is not in this conversation — take the name from ls.")));
        }
        return found;
    }

    /** 기본 채팅의 작업 공간에 파일을 복사한다. @return 놓인 이름 — 같은 이름이 있으면 비켜 선다 */
    String bring(String defaultChat, String person, Path file) {
        SessionInfo here = sessions.find(defaultChat, person).orElseThrow(() -> notFound(defaultChat));
        if (!sessions.hasWorkspace() || !person.equals(here.ownerId())) {
            throw new Refused(ToolResponse.PRECONDITION_NOT_MET, "This conversation has no place for files.");
        }
        String name = place(person, defaultChat, Map.of(file.getFileName().toString(), file)).get(0);
        // 부른 턴이 지금 돌고 있다 — 다음 턴까지 기다리지 않게 지금 넣어 준다.
        sessions.placeNow(person, defaultChat);
        return name;
    }

    private List<String> place(String person, String sessionId, Map<String, Path> handed) {
        List<String> placed = new ArrayList<>();
        for (Map.Entry<String, Path> file : handed.entrySet()) {
            try {
                placed.add(files.put(person, sessionId, file.getKey(), FileBody.of(file.getValue())).get(0).name());
            } catch (IOException | IllegalArgumentException e) {
                throw new Refused(ToolResponse.FILE_WRITE_ERROR, "'" + file.getKey() + "' could not be handed over: "
                        + files.failureReason(e));
            }
        }
        return placed;
    }

    private static Refused refused(SessionService.Rejected e) {
        if ("session.busy".equals(e.code())) {
            return new Refused(ToolResponse.PRECONDITION_NOT_MET, "That session is running on another server just now, so "
                    + "words cannot join it. Try again when it ends, or let the person say it there.");
        }
        return new Refused(ToolResponse.PRECONDITION_NOT_MET, "The session did not take it: " + e.getMessage() + ".");
    }

    /** @param readSessions 이 공감으로 읽음이 된 작업창 */
    record Reacted(List<MessageReactions.ReactionItem> reactions, List<String> readSessions) {
    }

    /**
     * 에이전트 대화의 말 하나에 공감을 달거나 뗀다. 방의 말은 방의 길({@link RoomService#react})로만 단다 — 자기 말과 회수한 말을
     * 거절하는 규칙이 거기 있다.
     *
     * @param add true 면 달기, false 면 떼기, null 이면 토글
     */
    Reacted react(String sessionId, String person, String entryId, String emoji, Boolean add) {
        SessionInfo there = sessions.find(sessionId, person)
                .orElseThrow(() -> new SessionService.Rejected("session.notFound", "no such session"));
        if (there.room()) {
            throw new SessionService.Rejected("session.isRoom", "this is a room between people; use /api/rooms");
        }
        MessageReactionStore.SessionReactResult result = reactions.reactInSession(sessionId, person, entryId, emoji, add);
        return switch (result.status()) {
            case OK -> new Reacted(result.reactions(),
                    result.added() ? seenByReaction(sessionId, person, result.workflowId()) : List.of());
            case BAD_EMOJI -> throw new SessionService.Rejected("request.invalid", "unsupported emoji");
            case NOT_FOUND, RECALLED -> throw new SessionService.Rejected("message.notFound", "no such message");
        };
    }

    /** 공감을 달 말과 카드에 보일 글. */
    record ReactionTarget(String title, String entryId, String text) {
    }

    /** 그 턴에서 공감을 달 말 — 마지막 답이거나, {@code question} 이면 턴을 연 질문이다. */
    ReactionTarget reactionTarget(String sessionId, String person, String workflowId, boolean question) {
        SessionInfo there = sessions.find(sessionId, person).filter(s -> !s.room()).orElseThrow(() -> notFound(sessionId));
        List<StoredEntry> turn = store.turnEntries(sessionId, workflowId, person);
        if (question) {
            Entry.UserMessage asked = TurnTexts.question(turn);
            if (asked != null) {
                return new ReactionTarget(there.title(), asked.id(), asked.text());
            }
        } else {
            Entry.AgentMessage last = null;
            for (StoredEntry e : turn) {
                if (e.completed() && e.entry() instanceof Entry.AgentMessage m) {
                    last = m;
                }
            }
            if (last != null) {
                return new ReactionTarget(there.title(), last.id(), TurnTexts.filled(AnswerBubbles.joined(last.text()), turn));
            }
        }
        throw new Refused(ToolResponse.INVALID_ARGUMENT, "Session '" + sessionId + "' has no such message with workflowId '"
                + workflowId + "'. Take it from ReadSessions.");
    }

    /**
     * 기본 채팅에서 작업창이 보낸 소식(턴 {@code workflowId})에 사람이 공감을 달았다. 그 소식을 보낸 작업창의 읽음 표시를
     * 기본 채팅에 전해진 답까지 올린다 — 지침을 보냈을 때({@link #seen})와 같다.
     */
    private List<String> seenByReaction(String defaultChat, String person, String workflowId) {
        List<String> marked = new ArrayList<>();
        try {
            for (String sessionId : links.deliveredSessions(defaultChat, workflowId)) {
                sessions.find(sessionId, person).filter(SessionInfo::unread)
                        .flatMap(there -> links.toldUpTo(defaultChat, sessionId, person, there.readAt()))
                        .ifPresent(at -> {
                            store.markRead(sessionId, person, at);
                            marked.add(sessionId);
                        });
            }
        } catch (RuntimeException e) {
            log.warn("[default-chat] 공감을 단 소식의 작업창 읽음 표시를 올리지 못했다: {}", e.toString());
        }
        return marked;
    }
}
