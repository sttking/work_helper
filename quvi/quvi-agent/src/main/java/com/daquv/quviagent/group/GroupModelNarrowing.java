package com.daquv.quviagent.group;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.llmsetting.LlmModelNarrowing;

/**
 * 적용되는 Group 이 허락한 모델 — 목록을 둔 Group 모두가 허락한 것(PID-I31). LLM 호출마다 불리므로 같은 사람·같은 자리의 답을 잠깐 쥔다.
 *
 * <p>트랩: 이 인스턴스의 바꿈은 곧바로 쥔 답을 버린다({@link GroupsChanged}). 다른 인스턴스의 바꿈은 쥐는 시간({@link #HOLD_MILLIS})
 * 만큼 늦게 닿는다 — 늘리면 닫힌 모델이 그만큼 더 불린다.
 */
@Component
class GroupModelNarrowing implements LlmModelNarrowing {

    static final long HOLD_MILLIS = 5_000;

    private record Key(String userId, boolean inConversation, Long universe) {
    }

    private record Held(long until, Optional<Set<String>> allowed) {
    }

    private final Memberships memberships;
    private final Accounts accounts;
    private final Clock clock;
    private final Map<Key, Held> held = new ConcurrentHashMap<>();

    GroupModelNarrowing(Memberships memberships, Accounts accounts) {
        this.memberships = memberships;
        this.accounts = accounts;
        this.clock = Clock.systemUTC();
    }

    @Override
    public Optional<Set<String>> allowedModelIds(String userId) {
        return read(new Key(userId, false, null));
    }

    @Override
    public Optional<Set<String>> allowedModelIds(String userId, Long universeId) {
        return read(new Key(userId, true, universeId));
    }

    @EventListener
    void changed(GroupsChanged event) {
        held.clear();
    }

    private Optional<Set<String>> read(Key key) {
        long now = clock.millis();
        Held h = held.get(key);
        if (h != null && h.until() > now) {
            return h.allowed();
        }
        if (held.size() > 10_000) {
            held.values().removeIf(v -> v.until() <= now);
        }
        // 대화 밖에서는 그 사람의 기본 Universe 를 대화의 Universe 로 본다.
        Long universe = key.inConversation() ? key.universe()
                : accounts.usable(key.userId()).map(Account::universeId).orElse(null);
        Optional<Set<String>> allowed = memberships.restrictions(key.userId(), universe).models();
        held.put(key, new Held(now + HOLD_MILLIS, allowed));
        return allowed;
    }
}
