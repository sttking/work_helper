package com.daquv.quviagent.relay;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import com.daquv.quviagent.mcp.McpConsentRequired;

/**
 * 연결하지 않은 서버를 사람에게 알린 때 — 사람마다 서버마다 하루에 한 번만 알린다. 대화마다 턴마다 알리면 그 서버와 무관한 일에도 붙는다.
 * 모델은 턴마다 안다({@link McpConsentRequired#forModel}). 이 프로세스의 기억이라 다시 뜨면 한 번 더 알린다.
 */
final class ConsentNotices {

    static final Duration AGAIN_AFTER = Duration.ofDays(1);

    private final Clock clock;
    private final Map<String, Map<String, Instant>> told = new ConcurrentHashMap<>();

    ConsentNotices(Clock clock) {
        this.clock = clock;
    }

    /** {@code pending} 가운데 지금 알릴 것 — 돌려준 것은 알린 것으로 적는다. 그새 연결한 서버는 잊어, 다시 끊기면 다시 알린다. */
    List<McpConsentRequired> due(String person, List<McpConsentRequired> pending) {
        if (person == null) {
            return pending;
        }
        if (pending.isEmpty()) {
            told.remove(person);
            return pending;
        }
        Instant now = clock.instant();
        Map<String, Instant> mine = told.computeIfAbsent(person, k -> new ConcurrentHashMap<>());
        Set<String> names = pending.stream().map(McpConsentRequired::server).collect(Collectors.toSet());
        mine.keySet().retainAll(names);
        return pending.stream().filter(p -> {
            boolean[] due = new boolean[1];
            mine.compute(p.server(), (server, at) -> {
                due[0] = at == null || !at.plus(AGAIN_AFTER).isAfter(now);
                return due[0] ? now : at;
            });
            return due[0];
        }).toList();
    }
}
