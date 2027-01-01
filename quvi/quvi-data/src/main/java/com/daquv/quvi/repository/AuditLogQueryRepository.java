package com.daquv.quvi.repository;

import com.daquv.quvi.dto.audit.AuditActionKindCounts;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.util.LikePatterns;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Audit Log 의 거르기·세기 — <b>읽기뿐이다</b>. append-only 는 {@link AuditLogRepository} 가 타입으로
 * 지키고, 이 class 는 SELECT 만 만든다.
 *
 * <p>걸린 조건의 절만 이어 붙인다 — 안 쓰는 파라미터를 null 로 bind 하면 PostgreSQL 이 LIKE 의 타입을
 * 추정하지 못해 터진다({@link TraceQueryRepository} 와 같은 이유).
 */
@Repository
public class AuditLogQueryRepository {

    // 갈래 열은 Action 으로 선다 — 갈래는 Action 과 요약에서 유도되는 값이라 DB 가 그 순서를 모른다.
    public static final ListSort<ListSort.Property> SORT = ListSort.of("time", Sort.Direction.DESC, Map.of(
            "time", ListSort.Property.of("loggedAt"),
            "actor", ListSort.Property.of("actor"),
            "action", ListSort.Property.of("action"),
            "target", ListSort.Property.nullable("target"),
            "allowed", ListSort.Property.of("allowed")));

    // Semantic Table·Column 의 옛 이름으로 적힌 줄의 대상 접두. 줄은 고쳐 쓰지 않으므로(append-only) 새 접두로 찾을 때
    // 옛 접두의 줄도 걸리게 읽을 때 잇는다 — 대상 문구를 UPDATE 로 옮기면 지난 줄이 조용히 바뀐다.
    private static final Map<String, String> RETIRED_TARGET_PREFIXES = Map.of("table ", "model ", "column ", "element ");

    private static final String EXECUTE_SQL_READS = "LOWER(a.action) = :action AND a.allowed = true AND a.loggedAt >= :from"
            + " AND a.loggedAt < :until";

    // 줄에 Universe 가 적히기 전의 줄 — 그 Universe 의 사람을 부르는 쪽이 준다. 적힌 줄과 겹치지 않아 둘을 더한다.
    private static final String BY_ACTORS = " AND a.universeId IS NULL AND a.actor IN :actors";
    private static final String BY_UNIVERSE = " AND a.universeId = :universeId";

    // 줄의 첫 sql 인자부터 끝까지 — sql 이 없거나 빈 줄에서는 다음 인자의 이름이나 빈 글자로 시작한다.
    private static final String SQL_ONWARD =
            "TRIM(SUBSTRING(CONCAT(' ', a.requestSummary), LOCATE(' sql=', CONCAT(' ', a.requestSummary)) + 5))";

    // sql 을 실어 온 호출만 — 이어 읽기는 sql 이 없거나, 비었거나, null 인 채로 온다. 줄을 읽어 세는 ExecuteSqlReads#sqlOf 와 같은
    // 판정이어야 규칙 점검과 화면의 질의 수가 맞는다. resultIndex 가 있는지로 가르지 않는다 — 질의도 resultIndex=null 을 실어 온다.
    private static final String CARRIES_SQL = "CONCAT(' ', a.requestSummary) LIKE '% sql=%'"
            + " AND " + SQL_ONWARD + " LIKE '_%' AND " + SQL_ONWARD + " <> 'null'"
            + Stream.of("null ", "resultIndex=", "offset=", "load=", "workflowId=", "conversationTriggerId=", "starterCheck=",
                    "inquiryPurpose").map(next -> " AND " + SQL_ONWARD + " NOT LIKE '" + next + "%'")
            .collect(Collectors.joining());

    private static final String BY_ACTOR = "a.actor";
    private static final String BY_HOUR = "year(a.loggedAt), month(a.loggedAt), day(a.loggedAt), hour(a.loggedAt)";

    @PersistenceContext
    private EntityManager entityManager;

    public TraceQueryRepository.Paged<AuditLog> find(AuditLogCondition condition, int page, int size) {
        return find(condition, SORT.defaults(), page, size);
    }

    public TraceQueryRepository.Paged<AuditLog> find(AuditLogCondition condition,
                                                     ListSort.Resolved<ListSort.Property> sort, int page, int size) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = where(condition, params);
        TypedQuery<Long> count = entityManager.createQuery(
                "SELECT COUNT(a) FROM AuditLog a" + where, Long.class);
        params.forEach(count::setParameter);
        return new TraceQueryRepository.Paged<>(page(condition, sort, page, size), count.getSingleResult());
    }

    /**
     * 그 page 의 줄만 — 줄 수는 세지 않는다. 세기는 조건에 맞는 줄을 끝까지 읽지만 page 는 정렬 순으로 읽다 차면 멈춘다 —
     * 화면은 이것을 먼저 그리고 건수({@link #count})는 따로 받는다.
     */
    public List<AuditLog> page(AuditLogCondition condition, ListSort.Resolved<ListSort.Property> sort, int page,
                               int size) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = where(condition, params);
        TypedQuery<AuditLog> query = entityManager.createQuery(
                "SELECT a FROM AuditLog a" + where + ListSort.orderBy(sort, "a", "auditLogId"),
                AuditLog.class);
        params.forEach(query::setParameter);
        return query.setFirstResult(PageBounds.offset(page, size)).setMaxResults(size).getResultList();
    }

    /**
     * 오래된 줄부터 {@code size} 줄 — {@code after} 다음 줄부터다(null 이면 처음부터). 다음 묶음은 받은 마지막 줄을 {@code after} 로
     * 넘겨 읽는다: offset 으로 넘기면 묶음마다 앞의 줄을 다시 훑어 파일 하나가 줄 수의 제곱만큼 읽는다.
     */
    public List<AuditLog> oldestFirst(AuditLogCondition condition, AuditLog after, int size) {
        Map<String, Object> params = new LinkedHashMap<>();
        StringBuilder where = new StringBuilder(where(condition, params));
        if (after != null) {
            // 같은 시각에 남은 줄은 id 로 가른다 — 시각만 보면 묶음 경계의 같은 시각 줄이 빠지거나 두 번 실린다.
            where.append(" AND (a.loggedAt > :afterAt OR (a.loggedAt = :afterAt AND a.auditLogId > :afterId))");
            params.put("afterAt", after.getLoggedAt());
            params.put("afterId", after.getAuditLogId());
        }
        TypedQuery<AuditLog> query = entityManager.createQuery(
                "SELECT a FROM AuditLog a" + where + " ORDER BY a.loggedAt ASC, a.auditLogId ASC", AuditLog.class);
        params.forEach(query::setParameter);
        return query.setMaxResults(size).getResultList();
    }

    /**
     * Universe 가 적히지 않은, 허용된 {@code ExecuteSql} 호출의 줄 — {@code [Long 줄 id, 행위자, 시각, 요청 요약]}, 오래된 순. 행위자는 줄에 적힌 글자
     * 그대로다(대소문자 접지 않음). 호출한 사람의 줄만 든다: 거절된 호출과 쓰기 줄({@code write.ExecuteSql})은 빠진다.
     *
     * <p>계약: {@code actors} 는 {@link com.daquv.quvi.util.InListChunks#SIZE} 이하여야 한다.
     */
    public List<Object[]> executeSqlReads(Collection<String> actors, LocalDateTime from, LocalDateTime until) {
        if (actors.isEmpty()) return List.of();
        return entityManager.createQuery("SELECT a.auditLogId, a.actor, a.loggedAt, a.requestSummary FROM AuditLog a"
                        + " WHERE " + EXECUTE_SQL_READS + BY_ACTORS + " ORDER BY a.loggedAt ASC, a.auditLogId ASC", Object[].class)
                .setParameter("action", "tool.executesql").setParameter("from", from).setParameter("until", until)
                .setParameter("actors", actors).getResultList();
    }

    /**
     * {@link #executeSqlReads} 와 같은 꼴로, 그 Universe 가 적힌 줄 — 행위자의 계정이 그 뒤 지워졌거나 옮겨 갔어도 든다.
     *
     * @param excludedActorKeys {@code AnomalyRules#excludedUserKeys} 의 꼴(대문자로 접은 id) — 이 사람들의 줄은 빠진다
     */
    public List<Object[]> executeSqlReadsIn(Long universeId, Collection<String> excludedActorKeys, LocalDateTime from,
                                            LocalDateTime until) {
        // 빈 NOT IN 은 DBMS 마다 다르게 읽힌다.
        String excluding = excludedActorKeys.isEmpty() ? "" : " AND UPPER(a.actor) NOT IN :excluded";
        TypedQuery<Object[]> query = entityManager.createQuery(
                        "SELECT a.auditLogId, a.actor, a.loggedAt, a.requestSummary FROM AuditLog a WHERE "
                                + EXECUTE_SQL_READS + BY_UNIVERSE + excluding
                                + " ORDER BY a.loggedAt ASC, a.auditLogId ASC", Object[].class)
                .setParameter("action", "tool.executesql").setParameter("from", from).setParameter("until", until)
                .setParameter("universeId", universeId);
        if (!excludedActorKeys.isEmpty()) query.setParameter("excluded", excludedActorKeys);
        return query.getResultList();
    }

    /**
     * {@link #executeSqlReads} 의 줄 가운데 {@code sql} 을 실어 온 것을 행위자별로 센 {@code (행위자, Long 수)}.
     *
     * <p>계약: {@code actors} 는 {@link com.daquv.quvi.util.InListChunks#SIZE} 이하여야 한다.
     */
    public List<Object[]> countExecuteSqlReadsByActor(Collection<String> actors, LocalDateTime from, LocalDateTime until) {
        return countExecuteSqlReads(BY_ACTOR, actors, from, until);
    }

    /** {@link #countExecuteSqlReadsByActor} 와 같은 꼴로, {@link #executeSqlReadsIn} 의 줄을 센다 — {@code actor} 가 null 이면 모든 사람. */
    public List<Object[]> countExecuteSqlReadsByActorIn(Long universeId, String actor, LocalDateTime from,
                                                        LocalDateTime until) {
        return countExecuteSqlReadsIn(BY_ACTOR, universeId, actor, from, until);
    }

    /**
     * {@link #countExecuteSqlReadsByActor} 의 줄을 시(時)별로 센 {@code (년, 월, 일, 시, Long 수)} — 년·월·일·시는
     * {@link WorkflowRepository#countUserTurnsByHour} 처럼 DB 에 적힌 벽시계(KST)다.
     */
    public List<Object[]> countExecuteSqlReadsByHour(Collection<String> actors, LocalDateTime from, LocalDateTime until) {
        return countExecuteSqlReads(BY_HOUR, actors, from, until);
    }

    /** {@link #countExecuteSqlReadsByHour} 와 같은 꼴로, {@link #executeSqlReadsIn} 의 줄을 센다 — {@code actor} 가 null 이면 모든 사람. */
    public List<Object[]> countExecuteSqlReadsByHourIn(Long universeId, String actor, LocalDateTime from,
                                                       LocalDateTime until) {
        return countExecuteSqlReadsIn(BY_HOUR, universeId, actor, from, until);
    }

    private List<Object[]> countExecuteSqlReads(String groups, Collection<String> actors, LocalDateTime from,
                                                LocalDateTime until) {
        if (actors.isEmpty()) return List.of();
        return entityManager.createQuery("SELECT " + groups + ", COUNT(a) FROM AuditLog a WHERE " + EXECUTE_SQL_READS
                        + BY_ACTORS + " AND " + CARRIES_SQL + " GROUP BY " + groups, Object[].class)
                .setParameter("action", "tool.executesql").setParameter("from", from).setParameter("until", until)
                .setParameter("actors", actors).getResultList();
    }

    private List<Object[]> countExecuteSqlReadsIn(String groups, Long universeId, String actor, LocalDateTime from,
                                                  LocalDateTime until) {
        TypedQuery<Object[]> query = entityManager.createQuery("SELECT " + groups + ", COUNT(a) FROM AuditLog a WHERE "
                        + EXECUTE_SQL_READS + BY_UNIVERSE + (actor == null ? "" : " AND a.actor = :actor")
                        + " AND " + CARRIES_SQL + " GROUP BY " + groups, Object[].class)
                .setParameter("action", "tool.executesql").setParameter("from", from).setParameter("until", until)
                .setParameter("universeId", universeId);
        if (actor != null) query.setParameter("actor", actor);
        return query.getResultList();
    }

    /**
     * DB 는 Action 으로 묶고 갈래는 {@link AuditActionKind#of} 가 정한다 — Action 의 가짓수는 경로 패턴 수만큼이라 줄
     * 수와 무관하다. 판정이 본문에 있는 경로(요약 규칙의 Action)만 줄째 읽는다 — 사람이 한 검토와 설정 카드라 줄이 적다.
     */
    public AuditActionKindCounts count(AuditLogCondition condition) {
        Map<AuditActionKind, Long> byKind = new EnumMap<>(AuditActionKind.class);
        Map<AuditActionKind, Long> blocked = new EnumMap<>(AuditActionKind.class);

        Map<String, Object> params = new LinkedHashMap<>();
        String where = where(condition, params);
        String summaryActions = summaryRuleActions(params);
        TypedQuery<Object[]> grouped = entityManager.createQuery(
                "SELECT a.action, a.allowed, COUNT(a) FROM AuditLog a" + where + " AND NOT (" + summaryActions + ")"
                        + " GROUP BY a.action, a.allowed", Object[].class);
        params.forEach(grouped::setParameter);
        for (Object[] row : grouped.getResultList()) {
            long n = ((Number) row[2]).longValue();
            tally(byKind, blocked, AuditActionKind.of((String) row[0], null), (Boolean) row[1], n);
        }

        TypedQuery<Object[]> rows = entityManager.createQuery(
                "SELECT a.action, a.allowed, a.requestSummary FROM AuditLog a" + where + " AND (" + summaryActions + ")",
                Object[].class);
        params.forEach(rows::setParameter);
        for (Object[] row : rows.getResultList()) {
            tally(byKind, blocked, AuditActionKind.of((String) row[0], (String) row[2]), (Boolean) row[1], 1L);
        }
        return new AuditActionKindCounts(byKind, blocked);
    }

    private static void tally(Map<AuditActionKind, Long> byKind, Map<AuditActionKind, Long> blocked, AuditActionKind kind,
                              Boolean allowed, long n) {
        byKind.merge(kind, n, Long::sum);
        if (!Boolean.TRUE.equals(allowed)) {
            blocked.merge(kind, n, Long::sum);
        }
    }

    private static String where(AuditLogCondition c, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (c.actor() != null && !c.actor().isBlank()) {
            where.append(" AND a.actor = :actor");
            params.put("actor", c.actor().trim());
        }
        if (c.actionKind() != null) {
            where.append(" AND (").append(kindPredicate(c.actionKind(), params)).append(")");
        }
        if (c.changesOrBlocked()) {
            where.append(" AND (").append(changesOrBlockedPredicate(params)).append(")");
        }
        if (c.actionPrefix() != null && !c.actionPrefix().isBlank()) {
            where.append(" AND a.action LIKE :actionPrefix");
            params.put("actionPrefix", c.actionPrefix() + "%");
        }
        if (c.target() != null && !c.target().isBlank()) {
            where.append(" AND (LOWER(a.target) LIKE :target" + LikePatterns.ESCAPE
                    + " OR LOWER(a.requestSummary) LIKE :target" + LikePatterns.ESCAPE);
            params.put("target", LikePatterns.containsLower(c.target()));
            String retired = retiredTargetOf(c.target());
            if (retired != null) {
                where.append(" OR LOWER(a.target) LIKE :retiredTarget" + LikePatterns.ESCAPE);
                params.put("retiredTarget", LikePatterns.containsLower(retired));
            }
            where.append(")");
        }
        if (c.from() != null) {
            where.append(" AND a.loggedAt >= :fromAt");
            params.put("fromAt", c.from().atStartOfDay());
        }
        if (c.to() != null) {
            where.append(" AND a.loggedAt < :toExclusive");
            params.put("toExclusive", c.to().plusDays(1).atStartOfDay());
        }
        if (c.allowed() != null) {
            where.append(" AND a.allowed = :allowed");
            params.put("allowed", c.allowed());
        }
        if (c.channel() != null) {
            where.append(" AND a.channel = :channel");
            params.put("channel", c.channel());
        }
        if (c.tokenId() != null && !c.tokenId().isBlank()) {
            where.append(" AND a.tokenId = :tokenId");
            params.put("tokenId", c.tokenId().strip());
        }
        if (c.requestId() != null && !c.requestId().isBlank()) {
            where.append(" AND a.requestId = :requestId");
            params.put("requestId", c.requestId().strip());
        }
        if (c.universe() != null) {
            where.append(" AND ").append(universePredicate(c.universe(), params));
        }
        return where.toString();
    }

    private static String retiredTargetOf(String fragment) {
        String q = fragment.strip().toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> e : RETIRED_TARGET_PREFIXES.entrySet()) {
            if (q.startsWith(e.getKey())) {
                return e.getValue() + q.substring(e.getKey().length());
            }
        }
        return null;
    }

    // 사람은 지금 배정으로 푼다 — 줄에는 Universe 가 적히지 않는다. 대상도 보는 것은 배정처럼 이 Universe 의 사람이
    // 대상인 줄(행위자는 Access Admin)도 그 Universe 의 일이라서다. 등록되지 않은 행위자(IdP·prospector·없는 id 로 한
    // 로그인 실패)는 어느 Universe 의 사람도 아니다.
    private static String universePredicate(AuditLogCondition.UniverseScope scope, Map<String, Object> params) {
        if (scope.universeId() == null) {
            return "1 = 0";
        }
        params.put("scopeUniverseId", scope.universeId());
        return "(a.actor IN (" + membersOf(scope, "ua") + ") OR a.target IN (" + membersOf(scope, "ut") + "))";
    }

    private static String membersOf(AuditLogCondition.UniverseScope scope, String u) {
        // 지운 계정은 배정이 비어 있다 — 거르지 않으면 기본 범위의 사람으로 잡힌다.
        return "SELECT " + u + ".userId FROM User " + u + " WHERE " + u + ".deletedAt IS NULL AND (" + u
                + ".universeId = :scopeUniverseId"
                + (scope.includesUnassigned() ? " OR " + u + ".universeId IS NULL" : "") + ")";
    }

    /**
     * 규칙 표를 그대로 옮긴 술어 — 줄의 갈래는 위에서부터 처음 맞는 규칙의 것이고, 어느 규칙에도 안 맞으면
     * {@link AuditActionKind#OTHER} 다.
     */
    private static String kindPredicate(AuditActionKind kind, Map<String, Object> params) {
        return kindOf(params) + " = '" + kind.name() + "'";
    }

    // 바꾼 갈래의 줄과 막힌 줄.
    private static String changesOrBlockedPredicate(Map<String, Object> params) {
        StringJoiner changes = new StringJoiner(", ", "(", ")");
        for (AuditActionKind kind : AuditActionKind.values()) {
            if (kind.isChange()) {
                changes.add("'" + kind.name() + "'");
            }
        }
        params.put("changesOrBlockedAllowed", false);
        return "a.allowed = :changesOrBlockedAllowed OR " + kindOf(params) + " IN " + changes;
    }

    /**
     * 줄의 갈래 — CASE 는 위에서부터 처음 맞는 WHEN 에서 멈춘다. 규칙마다 "앞의 규칙에 안 맞음" 을 덧붙이면 술어가 규칙 수의
     * 제곱으로 자라 세기가 줄마다 그것을 다 읽는다.
     */
    private static String kindOf(Map<String, Object> params) {
        StringBuilder kind = new StringBuilder("(CASE");
        for (int i = 0; i < AuditActionKind.RULES.size(); i++) {
            kind.append(" WHEN ").append(bind(params, i)).append(" THEN '")
                    .append(AuditActionKind.RULES.get(i).kind().name()).append("'");
        }
        return kind.append(" ELSE '").append(AuditActionKind.OTHER.name()).append("' END)").toString();
    }

    private static String bind(Map<String, Object> params, int index) {
        AuditActionKind.Rule rule = AuditActionKind.RULES.get(index);
        String name = "rule" + index;
        params.put(name, AuditActionKind.lower(rule.actionLike()));
        if (rule.summaryLike() == null) {
            return "LOWER(a.action) LIKE :" + name;
        }
        // IS NOT NULL 을 먼저 건다 — 요약이 NULL 인 줄에서 이 조각이 UNKNOWN 이 되지 않게.
        String summary = "ruleSummary" + index;
        params.put(summary, AuditActionKind.lower(rule.summaryLike()));
        return "(LOWER(a.action) LIKE :" + name + " AND a.requestSummary IS NOT NULL AND LOWER(a.requestSummary) LIKE :"
                + summary + ")";
    }

    /** 판정이 본문에 있는 규칙들의 Action — 이 Action 의 줄은 Action 만으로 갈래가 정해지지 않는다. */
    private static String summaryRuleActions(Map<String, Object> params) {
        StringJoiner any = new StringJoiner(" OR ");
        for (int i = 0; i < AuditActionKind.RULES.size(); i++) {
            if (AuditActionKind.RULES.get(i).summaryLike() != null) {
                String name = "summaryAction" + i;
                params.put(name, AuditActionKind.lower(AuditActionKind.RULES.get(i).actionLike()));
                any.add("LOWER(a.action) LIKE :" + name);
            }
        }
        return any.length() == 0 ? "1 = 0" : any.toString();
    }
}
