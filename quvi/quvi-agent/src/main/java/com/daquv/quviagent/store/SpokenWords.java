package com.daquv.quviagent.store;

import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quviagent.adapter.event.Entry;

/**
 * 보이스로 한 부탁이 에이전트에게 간 글과, 그 가운데 사람에게 보일 부탁. 오케스트레이터는 받은 글을 통째로 되돌려 주므로 기록하기 전에
 * 이것으로 가른다.
 *
 * <p>글의 모양으로 가르지 않는다 — 사람이 친 글에 같은 표시가 있으면 그 뒤가 말없이 숨는다. 여기 없는 글은 통째로 보인다.
 */
final class SpokenWords {

    // 보낸 말은 곧 되돌아온다 — 도는 턴에 보태 오래 기다리는 말까지 넉넉히 담는다.
    private static final int KEPT = 500;

    private record Sent(String sessionId, String whole) {
    }

    private final Map<Sent, Entry.UserMessage> sent = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Sent, Entry.UserMessage> eldest) {
            return size() > KEPT;
        }
    };

    /** @return 에이전트에게 보낼 글 */
    synchronized String keep(String sessionId, String text, String spoken) {
        Entry.UserMessage words = new Entry.UserMessage(null, text, false).withSpoken(text, spoken);
        Sent key = new Sent(sessionId, words.whole().strip());
        sent.remove(key);
        sent.put(key, words);
        return words.whole();
    }

    /** @return 보이스로 한 부탁이 아니거나 모르면 null */
    synchronized Entry.UserMessage find(String sessionId, String whole) {
        return whole == null ? null : sent.get(new Sent(sessionId, whole.strip()));
    }
}
