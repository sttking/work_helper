package com.daquv.quviagent.session;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.contract.Entries;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.Member;

/**
 * 한 Session 의 말·Node 가 wire 에 실을 작성자 — 참가자 표에서 이름을 찾는다. 이름은 보이기만 할 뿐 인가에 쓰지 않는다.
 *
 * <p>계약: 사용자 말에 작성자가 없으면(참가자 표가 생기기 전에 쓴 말) Session 을 만든 사람의 것이고, 그 밖의 말·Node 는 이 Session 의 에이전트의 것이다.
 */
final class Authors {

    private final String ownerId;
    private final String agentId;
    private final Map<String, String> names;

    Authors(String ownerId, String agentId, Map<String, String> names) {
        this.ownerId = ownerId;
        this.agentId = agentId;
        this.names = names;
    }

    static Authors of(SessionInfo info, List<Member> members, Map<String, String> names) {
        String agent = members.stream().filter(m -> Member.AGENT.equals(m.kind())).map(Member::id).findFirst()
                .orElse(null);
        return new Authors(info.ownerId(), agent, names);
    }

    /** 스트림에 나가는 말·Node 의 작성자. */
    Entries.Author of(Entry entry) {
        if (entry instanceof Entry.UserMessage m) {
            return of(Member.PERSON, m.authorId() != null ? m.authorId() : ownerId);
        }
        if (entry instanceof Entry.VoiceTalk t) {
            return of(Member.PERSON, t.authorId());
        }
        return of(Member.AGENT, agentId);
    }

    Entries.Author of(String kind, String id) {
        return id == null ? null : new Entries.Author(kind, id, names.get(id));
    }
}
