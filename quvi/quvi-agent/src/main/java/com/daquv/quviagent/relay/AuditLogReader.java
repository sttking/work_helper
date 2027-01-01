package com.daquv.quviagent.relay;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.contract.AuditApi;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

/**
 * 감사 줄을 읽는 길 — 지우는 길({@link QuringAuditLogRepository})과 따로 둔다. 거르기는 모두 매개변수로 묶고, 종류는
 * {@link AuditKind} 의 표 하나로 SQL 과 세기를 함께 가른다.
 */
@Component
class AuditLogReader {

    /** 줄 몇 개까지 읽을 수 있는가 — 몇 사람의 줄이거나 전부이거나 아무것도 아니다. */
    sealed interface Scope {
        record All() implements Scope {
        }

        /** Actor 가 이 계정들 가운데 하나인 줄 — 비었으면 {@link None} 과 같다. */
        record Actors(Set<String> userIds) implements Scope {
            public Actors {
                userIds = Set.copyOf(userIds);
            }
        }

        record None() implements Scope {
        }
    }

    /**
     * @param from    포함, null 이면 처음부터
     * @param to      제외, null 이면 끝까지
     * @param actor   Actor 의 조각(대소문자 무시)
     * @param target  Target·대화·Workflow·확인 id 의 조각(대소문자 무시)
     * @param changes 기본 보기(바뀐 것·막힌 것)만
     */
    record Filter(Scope scope, Instant from, Instant to, String actor, AuditKind kind, String target, Boolean allowed,
                  boolean changes) {
    }

    /** 표 머리로 고르는 열 — 같은 값 사이는 시각·줄 번호가 같은 방향으로 가른다. Actor·Target 은 빈 값이 방향과 상관없이 끝이다. */
    enum Column {
        TIME("loggedAt", false), ACTOR("actor", true), ACTION("verb", false), TARGET("target", true),
        ALLOWED("allowed", false);

        private final String path;
        private final boolean nullable;

        Column(String path, boolean nullable) {
            this.path = path;
            this.nullable = nullable;
        }
    }

    record Sort(Column column, boolean ascending) {
        static final Sort NEWEST_FIRST = new Sort(Column.TIME, false);
    }

    private static final char ESCAPE = '!';
    private static final int IN_CHUNK = 500;

    private final EntityManager em;

    AuditLogReader(EntityManager em) {
        this.em = em;
    }

    @Transactional(readOnly = true)
    public AuditApi.AuditPage page(Filter f, Sort sort, int page, int size) {
        if (nothing(f.scope())) {
            return new AuditApi.AuditPage(List.of(), page, size, false);
        }
        Where w = where(f, true);
        TypedQuery<QuringAuditLog> q = em.createQuery("SELECT a FROM QuringAuditLog a" + w.sql() + orderBy(sort),
                QuringAuditLog.class);
        w.params().forEach(q::setParameter);
        // 한 줄 더 읽어 다음 쪽이 있는지 안다 — 세기를 기다리지 않고 줄을 낸다.
        List<QuringAuditLog> rows = q.setFirstResult(page * size).setMaxResults(size + 1).getResultList();
        boolean more = rows.size() > size;
        List<AuditApi.AuditLine> items = new ArrayList<>();
        for (QuringAuditLog a : more ? rows.subList(0, size) : rows) {
            items.add(line(a));
        }
        return new AuditApi.AuditPage(items, page, size, more);
    }

    @Transactional(readOnly = true)
    public AuditApi.AuditCounts counts(Filter f) {
        Map<String, Long> kinds = new LinkedHashMap<>();
        for (AuditKind k : AuditKind.values()) {
            kinds.put(k.name(), 0L);
        }
        if (nothing(f.scope())) {
            return new AuditApi.AuditCounts(0, 0, kinds, 0);
        }
        // verb·allowed 쌍마다 한 번 센다 — 종류와 보기는 그 쌍에서 갈리므로 나머지는 여기서 더한다.
        Where w = where(f, false);
        TypedQuery<Object[]> q = em.createQuery("SELECT a.verb, a.allowed, COUNT(a) FROM QuringAuditLog a" + w.sql()
                + " GROUP BY a.verb, a.allowed", Object[].class);
        w.params().forEach(q::setParameter);
        Map<AuditKind, Long> perKind = new EnumMap<>(AuditKind.class);
        long changes = 0;
        long all = 0;
        long blocked = 0;
        for (Object[] row : q.getResultList()) {
            AuditKind kind = AuditKind.of((String) row[0]);
            boolean allowed = Boolean.TRUE.equals(row[1]);
            long n = ((Number) row[2]).longValue();
            perKind.merge(kind, n, Long::sum);
            if (!allowed) {
                blocked += n;
            }
            if (f.kind() != null && f.kind() != kind) {
                continue;
            }
            all += n;
            if (!kind.quiet() || !allowed) {
                changes += n;
            }
        }
        perKind.forEach((k, n) -> kinds.put(k.name(), n));
        return new AuditApi.AuditCounts(changes, all, kinds, blocked);
    }

    private static boolean nothing(Scope scope) {
        return scope instanceof Scope.None || scope instanceof Scope.Actors a && a.userIds().isEmpty();
    }

    // NULL 의 기본 자리는 DBMS 마다 달라 빈 값을 담을 수 있는 열은 NULLS LAST 를 적는다.
    private static String orderBy(Sort sort) {
        String dir = sort.ascending() ? " ASC" : " DESC";
        String time = "a.loggedAt" + dir + ", a.auditLogId" + dir;
        if (sort.column() == Column.TIME) {
            return " ORDER BY " + time;
        }
        return " ORDER BY a." + sort.column().path + dir + (sort.column().nullable ? " NULLS LAST" : "") + ", " + time;
    }

    private record Where(String sql, Map<String, Object> params) {
    }

    // withKindAndView 가 거짓이면 종류·보기를 빼고 거른다 — 종류별 수는 그 둘을 무시한다.
    private static Where where(Filter f, boolean withKindAndView) {
        List<String> c = new ArrayList<>();
        Map<String, Object> p = new HashMap<>();
        if (f.scope() instanceof Scope.Actors actors) {
            // Oracle 은 IN 목록이 1000개를 넘으면 실패한다 — 몇 묶음의 OR 로 나눈다.
            List<String> ids = new ArrayList<>(new TreeSet<>(actors.userIds()));
            List<String> parts = new ArrayList<>();
            for (int from = 0, n = 0; from < ids.size(); from += IN_CHUNK, n++) {
                parts.add("a.actor IN :actors" + n);
                p.put("actors" + n, ids.subList(from, Math.min(from + IN_CHUNK, ids.size())));
            }
            c.add("(" + String.join(" OR ", parts) + ")");
        }
        if (f.from() != null) {
            c.add("a.loggedAt >= :from");
            p.put("from", utc(f.from()));
        }
        if (f.to() != null) {
            c.add("a.loggedAt < :to");
            p.put("to", utc(f.to()));
        }
        if (f.actor() != null) {
            c.add("LOWER(a.actor) LIKE :actor ESCAPE '" + ESCAPE + "'");
            p.put("actor", contains(f.actor()));
        }
        if (f.target() != null) {
            String like = " LIKE :target ESCAPE '" + ESCAPE + "'";
            c.add("(LOWER(a.target)" + like + " OR LOWER(a.sessionId)" + like + " OR LOWER(a.workflowId)" + like
                    + " OR LOWER(a.confirmationId)" + like + ")");
            p.put("target", contains(f.target()));
        }
        if (f.allowed() != null) {
            c.add("a.allowed = :allowed");
            p.put("allowed", f.allowed());
        }
        if (withKindAndView && f.kind() != null) {
            if (f.kind() == AuditKind.OTHER) {
                c.add("a.verb NOT IN :kindVerbs");
                p.put("kindVerbs", AuditKind.notOther());
            } else {
                c.add("a.verb IN :kindVerbs");
                p.put("kindVerbs", AuditKind.verbsOf(f.kind()));
            }
        }
        if (withKindAndView && f.changes()) {
            c.add("(a.verb IN :changeVerbs OR a.allowed = :blocked)");
            p.put("changeVerbs", AuditKind.changes());
            p.put("blocked", Boolean.FALSE);
        }
        return new Where(c.isEmpty() ? "" : " WHERE " + String.join(" AND ", c), p);
    }

    private static AuditApi.AuditLine line(QuringAuditLog a) {
        return new AuditApi.AuditLine(a.getAuditLogId(), a.getLoggedAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                a.getActor(), a.getVerb(), AuditKind.of(a.getVerb()).name(), a.getTarget(), a.isAllowed(),
                a.getReason(), a.getSessionId(), a.getWorkflowId(), a.getConfirmationId(), a.getArgBytes(),
                a.getResultBytes(), a.getTokenId(), a.getCallId(), a.getBasis(), a.getLimitVersion());
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    // 사람이 친 조각의 % _ 가 와일드카드로 읽히지 않게 걷는다.
    private static String contains(String fragment) {
        StringBuilder b = new StringBuilder("%");
        for (char ch : fragment.toLowerCase(Locale.ROOT).toCharArray()) {
            if (ch == '%' || ch == '_' || ch == ESCAPE) {
                b.append(ESCAPE);
            }
            b.append(ch);
        }
        return b.append('%').toString();
    }
}
