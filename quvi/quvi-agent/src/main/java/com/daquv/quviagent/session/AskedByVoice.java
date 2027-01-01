package com.daquv.quviagent.session;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.StoredEntry;
import com.daquv.quviagent.store.SubSessionStore;
import com.daquv.quviagent.store.SubSessionStore.Report;
import com.daquv.quviagent.store.SubSessionStore.Turn;
import com.daquv.quviagent.words.Words;

/**
 * 나중에 전하는 소식이 보이스로 부탁한 일의 것인가. 그 일을 시작한 때에 그 대화의 턴이 답하던 사람의 말로 가린다 — 그 뒤에 온 말은 보지
 * 않는다.
 */
final class AskedByVoice {

    // 다시 떠 이어진 턴이 이보다 길게 이어지면 글로 한 부탁으로 본다.
    private static final int TURNS_BACK = 20;

    private final SessionStore store;
    private final SubSessionStore links;

    AskedByVoice(SessionStore store, SubSessionStore links) {
        this.store = store;
        this.links = links;
    }

    /** 기본 채팅에 전할 것이 보이스로 부탁한 일의 결과나 질문인가. 앱이 하는 말과 맡기지 않은 턴의 답은 아니다. */
    boolean handed(Report report, String person) {
        return !report.idle() && !report.held() && !report.ownAnswer() && links.handedAt(report.workflowId())
                .filter(at -> at(report.parentSessionId(), person, at)).isPresent();
    }

    /** {@code when}(UTC)에 그 대화에서 시작한 일이 보이스로 부탁한 것인가. 그때까지 글로 친 말이 섞였으면 아니다. */
    boolean at(String sessionId, String person, LocalDateTime when) {
        long until = when.toInstant(ZoneOffset.UTC).toEpochMilli();
        for (Turn turn : links.turnsUpTo(sessionId, when, TURNS_BACK)) {
            List<Entry.UserMessage> words = store.turnEntries(sessionId, turn.workflowId(), person).stream()
                    .filter(e -> e.at() == null || e.at() <= until).map(StoredEntry::entry)
                    .filter(Entry.UserMessage.class::isInstance).map(Entry.UserMessage.class::cast).toList();
            List<Entry.UserMessage> persons = words.stream().filter(w -> w.joined() || turn.startedBy() == null)
                    .filter(w -> SubSessionMessages.originOf(w.text()) == null).toList();
            if (!persons.isEmpty()) {
                return persons.stream().allMatch(AskedByVoice::spoken);
            }
            // 끊긴 턴을 이은 턴은 그 앞의 부탁에 답한다.
            if (!SubSessionStore.STARTED_BY_RESTART.equals(turn.startedBy())) {
                return words.stream().anyMatch(w -> !w.joined() && spoken(w));
            }
        }
        return false;
    }

    // 글로 고친 부탁과 회의를 넘긴 말에도 함께 간 것이 있다 — 표시로 시작하는 것만이다.
    private static boolean spoken(Entry.UserMessage said) {
        return said.spoken() != null && Words.every("sub.byVoice").stream().anyMatch(said.spoken()::startsWith);
    }
}
