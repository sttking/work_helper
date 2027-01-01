package com.daquv.quviagent.session;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.askorder.Ask;
import com.daquv.quviagent.askorder.AskText;
import com.daquv.quviagent.askorder.Asks;
import com.daquv.quviagent.coordination.Sweeper;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.HandedCard;
import com.daquv.quviagent.store.SessionStore.SessionInfo;

import lombok.extern.slf4j.Slf4j;

/**
 * 다른 사람의 에이전트가 Ask Order 로 물은 것을 받는 사람 앞에 세우고 그 사람의 답을 받는다.
 *
 * <p>불변식: 이 카드는 대화의 열린 질문이 아니다. 대화의 기록에 질문으로 적지 않고 묻는 일의 표에서 읽어 세우므로, 대화에 한 말도 기본
 * 채팅의 에이전트도 답이 되지 못한다. 답은 {@link #answer} 하나로만 오고, 그것을 부르는 곳은 사람이 누르는 화면의 요청뿐이어야 한다.
 */
@Slf4j
final class AskCards implements Sweeper {

    static final String ID = "ask-order-";
    // 대화의 카드 번호는 숫자뿐이라 겹치지 않는다.
    private static final String NO = "A";
    static final int ANSWER_MAX = 4_000;
    private static final int PER_ROUND = 200;
    private static final int TITLE_CHARS = 60;

    /**
     * @param by     누구의 에이전트가 물었는가
     * @param reason 왜 묻고 무엇을 찾아봤는가
     * @param before 앞서 물은 사람의 이름, 물은 순서대로
     * @param decides 답이 곧 서버의 쓰기다 — 무엇을 정하는지는 카드를 열 때 서버가 이 사람에게 묻는다({@link AskDecisions})
     */
    record AskedBy(String by, String reason, List<String> before, boolean decides) {
    }

    record Standing(HandedCard card, AskedBy asked) {
    }

    private final Asks asks;
    private final SubSessions subSessions;
    private final SessionService sessions;
    private final SessionStore store;
    private final Accounts accounts;

    AskCards(Asks asks, SubSessions subSessions, SessionService sessions, SessionStore store, Accounts accounts) {
        this.asks = asks;
        this.subSessions = subSessions;
        this.sessions = sessions;
        this.store = store;
        this.accounts = accounts;
    }

    // ===== 세우기 =====

    @Override
    public String name() {
        return "ask-card";
    }

    /** 다음 사람으로 넘기는 정리({@code ask}) 뒤에 돈다. */
    @Override
    public int order() {
        return 1;
    }

    @Override
    public int sweep() {
        return stand();
    }

    /** 물었지만 아직 카드가 없는 사람 앞에 카드를 세운다. 모델은 돌지 않는다. */
    int stand() {
        int stood = 0;
        for (Ask.Uncarded next : asks.uncarded(PER_ROUND)) {
            try {
                stood += stand(next.ask(), next.person()) ? 1 : 0;
            } catch (RuntimeException e) {
                log.warn("[ask] {} 의 카드를 세우지 못했다 — 다음에 다시: {}", next.ask().id(), e.toString());
            }
        }
        return stood;
    }

    private boolean stand(Ask ask, String person) {
        Map<String, String> names = accounts.usableNames();
        AskText text = AskText.of(ask);
        String by = nameOf(ask.asker(), names);
        String opened = sessions.createUnattended(person, names.get(person), ask.universeId(), null).id();
        boolean stands = false;
        try {
            sessions.rename(opened, person, TurnTexts.clip(text.question().strip().lines().findFirst().orElse(by),
                    TITLE_CHARS));
            store.recordSaid(opened, person, new Entry.SystemMessage(ID + ask.id(), Entry.SystemMessage.ASKED, by,
                    words(text)));
            // 사람을 부르는 것은 카드 하나다 — 대화에 선 글까지 읽지 않은 말로 남으면 두 번 부른다. 카드는 읽은 때보다 뒤에 서야 부른다.
            long read = sessions.markRead(opened, person, null);
            stands = asks.carded(ask.id(), person, opened, LocalDateTime.ofInstant(Instant.ofEpochMilli(read + 1_000),
                    ZoneOffset.UTC));
        } finally {
            if (!stands) {
                sessions.delete(opened, person);
            }
        }
        if (stands) {
            store.markListChanged(opened);
        }
        return stands;
    }

    private static String words(AskText text) {
        return text.question() + "\n\n" + text.reason()
                + (text.options().isEmpty() ? "" : "\n\n- " + String.join("\n- ", text.options()));
    }

    private static String nameOf(String person, Map<String, String> names) {
        String name = names.get(person);
        return name == null || name.isBlank() ? person : name;
    }

    // ===== 읽기 =====

    /** 그 사람의 답을 기다리는 카드, 먼저 선 것부터. 그 사람이 지운 대화의 것은 아니다. */
    List<Standing> standing(String person) {
        return shown(asks.standing(person), person);
    }

    /** 그 사람이 답한 카드, 나중에 답한 것부터. */
    List<Standing> answered(String person, int limit) {
        return shown(asks.answeredBy(person, limit), person);
    }

    private List<Standing> shown(List<Ask.Card> cards, String person) {
        if (cards.isEmpty()) {
            return List.of();
        }
        Map<String, String> names = accounts.usableNames();
        return cards.stream().flatMap(c -> sessions.find(c.sessionId(), person).map(s -> shown(c, s, names)).stream())
                .toList();
    }

    private static Standing shown(Ask.Card card, SessionInfo session, Map<String, String> names) {
        Ask ask = card.ask();
        AskText text = AskText.of(ask);
        String id = ID + ask.id();
        Entry.Question question = new Entry.Question(id, text.question(), List.of(), true,
                List.of(new UserQuestion("", text.question(),
                        text.options().stream().map(o -> new UserQuestion.Option(o, null)).toList(), false)),
                ask.answer(), true, NO + ask.id());
        LocalDateTime at = ask.closedAt() == null ? card.at() : ask.closedAt();
        int mine = ask.asked().stream().filter(a -> a.person().equals(card.person())).mapToInt(Ask.Asked::step)
                .findFirst().orElse(0);
        return new Standing(new HandedCard(session.id(), session.title(), id, question, null, false,
                at.toInstant(ZoneOffset.UTC).toEpochMilli()),
                new AskedBy(nameOf(ask.asker(), names), text.reason(), ask.asked().stream().filter(a -> a.step() < mine)
                        .map(a -> nameOf(a.person(), names)).toList(), text.decision() != null));
    }

    // ===== 답 =====

    static boolean isAsk(String questionId) {
        return questionId.startsWith(ID);
    }

    /**
     * 그 사람이 카드에서 누른 것. 사람의 화면이 보낸 요청에서만 부른다.
     *
     * @param passes 답이 아니라 자기가 정할 일이 아니라는 말
     */
    void answer(String sessionId, String person, String questionId, Answer answer, boolean passes) {
        Ask ask = asked(sessionId, person, questionId);
        if (!passes && AskText.of(ask).decision() != null) {
            throw new SessionService.Rejected("request.invalid", "this ask is decided on the card its server shows");
        }
        String text = answer.text() == null ? "" : answer.text().strip();
        if (!passes && (text.isEmpty() || text.length() > ANSWER_MAX)) {
            throw new SessionService.Rejected("request.invalid", "an answer of 1 to " + ANSWER_MAX + " characters is required");
        }
        Asks.Reply reply = passes ? asks.pass(ask.id(), person) : asks.answer(ask.id(), person, text);
        refuseUnlessTaken(reply, person);
        if (passes) {
            putAway(sessionId, person);
            stand();
        } else {
            settled(reply.ask(), person);
        }
    }

    /** 그 대화에 이 사람 앞으로 선 카드의 Ask. 없으면 거절한다. */
    Ask asked(String sessionId, String person, String questionId) {
        Ask ask = isAsk(questionId) ? find(questionId) : null;
        if (ask == null || ask.asked().stream()
                .noneMatch(a -> a.person().equals(person) && sessionId.equals(a.cardSession()))) {
            throw new SessionService.Rejected("question.notFound", "no such question");
        }
        return ask;
    }

    void refuseUnlessTaken(Asks.Reply reply, String person) {
        switch (reply.outcome()) {
            case TAKEN -> {
            }
            case CLOSED -> throw new SessionService.Rejected("ask.closed", reply.ask().state() == Ask.State.DECIDING
                    ? subSessions.messages(person).askBeingDecided() : subSessions.messages(person)
                    .askClosed(reply.ask().answeredBy() == null ? null
                            : nameOf(reply.ask().answeredBy(), accounts.usableNames())));
            case REFUSED -> throw new SessionService.Rejected("ask.refused", subSessions.messages(person).askRefused());
        }
    }

    private Ask find(String questionId) {
        try {
            return asks.find(Long.parseLong(questionId.substring(ID.length())));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 끝난 것의 카드를 거둔다. @param answeredBy 답한 사람 — 그 대화는 목록에 둔다. 없으면 null */
    void settled(Ask ask, String answeredBy) {
        for (Ask.Asked one : ask.asked()) {
            if (one.cardSession() == null) {
                continue;
            }
            if (one.person().equals(answeredBy)) {
                store.markListChanged(one.cardSession());
            } else {
                putAway(one.cardSession(), one.person());
            }
        }
    }

    // 카드는 표에서 읽는 것이라 이미 사라졌다 — 목록에서 빠지지 않아도 답은 끝난 것이다.
    private void putAway(String sessionId, String person) {
        try {
            sessions.finish(sessionId, person);
            store.markListChanged(sessionId);
        } catch (RuntimeException e) {
            log.warn("[ask] 카드가 섰던 대화 {} 를 끝내지 못했다: {}", sessionId, e.toString());
        }
    }
}
