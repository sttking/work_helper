package com.daquv.quviagent.commandrule;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** 시험의 항상 승인받기 패턴 — 표 대신 지도에 두고, 더한 차례가 시각의 차례가 되게 한 번에 1초씩 가는 시계로 쓴다. */
public final class InMemoryAlwaysAsk {

    private InMemoryAlwaysAsk() {
    }

    public static AlwaysAskPatterns patterns() {
        Map<QuringAlwaysAskPattern.Key, QuringAlwaysAskPattern> rows = new LinkedHashMap<>();
        QuringAlwaysAskPatternRepository repository = mock(QuringAlwaysAskPatternRepository.class);
        when(repository.existsById(any())).thenAnswer(i -> rows.containsKey(i.<QuringAlwaysAskPattern.Key>getArgument(0)));
        when(repository.saveAndFlush(any())).thenAnswer(i -> {
            QuringAlwaysAskPattern p = i.getArgument(0);
            rows.put(new QuringAlwaysAskPattern.Key(p.getHostKind(), p.getHostName(), p.getPattern()), p);
            return p;
        });
        doAnswer(i -> rows.remove(i.<QuringAlwaysAskPattern.Key>getArgument(0))).when(repository).deleteById(any());
        when(repository.findByHostKindAndHostNameOrderByAddedAtAscPatternAsc(anyString(), anyString())).thenAnswer(i -> rows.values()
                .stream().filter(p -> p.getHostKind().equals(i.getArgument(0)) && p.getHostName().equals(i.getArgument(1)))
                .sorted(Comparator.comparing(QuringAlwaysAskPattern::getAddedAt)).toList());
        AtomicLong seconds = new AtomicLong(Instant.parse("2026-12-22T00:00:00Z").getEpochSecond());
        Clock ticking = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochSecond(seconds.incrementAndGet());
            }
        };
        return new AlwaysAskPatterns(repository, ticking);
    }
}
