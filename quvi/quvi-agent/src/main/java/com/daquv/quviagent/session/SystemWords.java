package com.daquv.quviagent.session;

import java.util.Optional;
import java.util.UUID;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.store.PersonCallStore;
import com.daquv.quviagent.store.SessionStore;

/** 시스템이 사람에게 하는 말이 서는 자리 — 켜 둔 기본 채팅이 있으면 거기 서고 사람을 부른다. 없으면 부르는 쪽이 정한 대화다. */
final class SystemWords {

    private final SessionService sessions;
    private final SessionStore store;
    private final SubSessions subSessions;
    private final PersonCallStore calls;
    private final PhoneCalls phones;

    SystemWords(SessionService sessions, SessionStore store, SubSessions subSessions, PersonCallStore calls,
                PhoneCalls phones) {
        this.sessions = sessions;
        this.store = store;
        this.subSessions = subSessions;
        this.calls = calls;
        this.phones = phones;
    }

    static String newId() {
        return "system-" + UUID.randomUUID().toString().substring(0, 8);
    }

    Optional<String> defaultChatOf(String person) {
        return subSessions.defaultChatOf(person).filter(s -> subSessions.usable(s, person));
    }

    void sayInDefaultChat(String chat, String person, Entry.SystemMessage message) {
        // 부름을 먼저 적는다 — 말이 선 신호를 받은 화면이 곧바로 부름을 읽는다.
        String callId = calls.open(person, chat);
        try {
            store.recordSaid(chat, person, message);
        } catch (RuntimeException e) {
            calls.withdraw(callId);
            throw e;
        }
        phones.ringLater(person, chat, callId);
    }

    /**
     * 어느 대화의 일도 아닌 말 — 기본 채팅이 없으면 {@code title} 로 새 대화를 연다.
     *
     * @throws SessionService.Rejected 대화를 열 수 없을 때
     */
    void say(String person, String personName, String title, Entry.SystemMessage message) {
        String chat = defaultChatOf(person).orElse(null);
        if (chat != null) {
            sayInDefaultChat(chat, person, message);
            return;
        }
        String opened = sessions.createUnattended(person, personName, null, null).id();
        sessions.rename(opened, person, title);
        store.recordSaid(opened, person, message);
    }
}
