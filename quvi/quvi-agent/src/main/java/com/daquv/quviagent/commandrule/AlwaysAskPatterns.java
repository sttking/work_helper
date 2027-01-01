package com.daquv.quviagent.commandrule;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/**
 * 서버마다의 항상 승인받기 패턴 — 관리자가 서버 하나에 더한 평문이고, 그것이 든 명령·경로는 무엇이 어떻든 묻는다(RD-I4). 패턴은 묻는 것을 더할 뿐
 * 무엇도 묻지 않게 만들지 못한다. 에이전트의 도구는 이것을 읽지도 쓰지도 않는다.
 *
 * <p>계약: 누가 더하고 빼는지는 부르는 쪽이 묻는다(서버 화면의 관리자). 답의 거절 이유는 서버 화면의 코드({@code empty}·{@code too-long}·
 * {@code duplicate}·{@code not-found})다.
 */
@Slf4j
@Service
public class AlwaysAskPatterns {

    /** 패턴 하나의 글자 수 상한. */
    public static final int MAX = 200;

    static final String EMPTY = "empty";
    static final String TOO_LONG = "too-long";
    static final String DUPLICATE = "duplicate";
    static final String NOT_FOUND = "not-found";

    private final QuringAlwaysAskPatternRepository rows;
    private final Clock clock;

    @Autowired
    AlwaysAskPatterns(QuringAlwaysAskPatternRepository rows) {
        this(rows, Clock.systemUTC());
    }

    AlwaysAskPatterns(QuringAlwaysAskPatternRepository rows, Clock clock) {
        this.rows = rows;
        this.clock = clock;
    }

    /** 서버 하나의 패턴, 더한 차례로 — 없으면 빈 목록. */
    public List<String> of(RuleKind kind, String host) {
        if (host == null || host.isEmpty()) {
            return List.of();
        }
        return rows.findByHostKindAndHostNameOrderByAddedAtAscPatternAsc(wire(kind), host).stream()
                .map(QuringAlwaysAskPattern::getPattern).toList();
    }

    /** 패턴을 앞뒤 공백을 걷어 더한다 — 더했으면 null, 아니면 거절 이유. */
    public String add(RuleKind kind, String host, String raw, String by) {
        String p = raw == null ? "" : raw.strip();
        if (p.isEmpty()) {
            return EMPTY;
        }
        if (p.length() > MAX) {
            return TOO_LONG;
        }
        if (rows.existsById(new QuringAlwaysAskPattern.Key(wire(kind), host, p))) {
            return DUPLICATE;
        }
        try {
            rows.saveAndFlush(new QuringAlwaysAskPattern(wire(kind), host, p, by, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)));
        } catch (DataIntegrityViolationException sameMoment) {
            return DUPLICATE;
        }
        log.info("[always-ask] added kind={} host={} length={} by={}", wire(kind), host, p.length(), by);
        return null;
    }

    /** 패턴 하나를 뺀다 — 뺐으면 null, 아니면 거절 이유. 200자를 넘는 것은 있을 수 없으니 없는 것이다. */
    public String remove(RuleKind kind, String host, String raw, String by) {
        String p = raw == null ? "" : raw.strip();
        if (p.isEmpty()) {
            return EMPTY;
        }
        QuringAlwaysAskPattern.Key key = new QuringAlwaysAskPattern.Key(wire(kind), host, p);
        if (p.length() > MAX || !rows.existsById(key)) {
            return NOT_FOUND;
        }
        rows.deleteById(key);
        log.info("[always-ask] removed kind={} host={} by={}", wire(kind), host, by);
        return null;
    }

    static String wire(RuleKind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }
}
