package com.daquv.quvi.repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;

import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceRecorder;
import com.daquv.quvi.util.LikePatterns;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;

/**
 * 분석 근거 기록이 있는 turn 을 Semantic Layer 항목 tag 로 거른다 — {@link AnalysisEvidenceRecorder} 가 남긴 tag 행에
 * 값 하나의 일치로 건다. 조건은 쓰는 것만 붙인다({@link TraceQueryRepository} 와 같은 이유).
 */
@Repository
public class AnalysisEvidenceQueryRepository {

    /**
     * channel 값 하나 — 사용자가 친 질문(대화·API). 테스트·콘솔 agent·리포트 turn 은 빠진다. channel 을 비우면 거르지 않는다.
     */
    public static final String CHANNEL_QUESTIONS = "QUESTIONS";

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * @param requiredTags 전부 걸려야 하는 tag (항목·channel·단계·유형)
     * @param excludedTag  걸리면 빠지는 tag — "후보만" 은 항목 tag 는 있고 {@code :used} 는 없는 것
     * @param userId       행위자 id 조각 (대소문자 무시). {@code exactUser} 면 그 id 하나
     * @param channel      발화 행으로 거는 channel — {@link #appendChannel}. 비우면 거르지 않는다
     * @param scope        Trace 와 같은 Universe 판정(발화가 답한 Universe) — null 이면 걸지 않는다. 기록의 Universe tag
     *                     로는 걸지 않는다 — 기록이 없는 발화(질문 수)와 한 자로 세야 한다
     * @param from         이 날부터(포함), {@code to} 는 이 날까지(포함)
     */
    public record Condition(List<String> requiredTags, String excludedTag, String userId, boolean exactUser,
                            String channel, TraceScope scope, LocalDate from, LocalDate to) {}

    /** 기록 목록의 정렬 — 쪽이 답변 단위라 답변(Workflow)의 열만 고를 수 있다. 기록 본문의 칸은 text_store 에 산다. */
    public static final ListSort<ListSort.Property> RECORD_SORT = ListSort.of("time", Sort.Direction.DESC, Map.of(
            "time", ListSort.Property.of("workflowStart"),
            "user", ListSort.Property.nullable("userId")));

    public TraceQueryRepository.Paged<Workflow> findWorkflows(Condition condition, int page, int size) {
        return findWorkflows(condition, RECORD_SORT.defaults(), page, size);
    }

    public TraceQueryRepository.Paged<Workflow> findWorkflows(Condition condition,
                                                              ListSort.Resolved<ListSort.Property> sort,
                                                              int page, int size) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = where(condition, params);
        TypedQuery<Workflow> query = entityManager.createQuery(
                "SELECT w FROM Workflow w" + where + ListSort.orderBy(sort, "w", "workflowId"), Workflow.class);
        TypedQuery<Long> count = entityManager.createQuery("SELECT COUNT(w) FROM Workflow w" + where, Long.class);
        params.forEach((name, value) -> {
            query.setParameter(name, value);
            count.setParameter(name, value);
        });
        List<Workflow> content = query.setFirstResult(PageBounds.offset(page, size)).setMaxResults(size).getResultList();
        return new TraceQueryRepository.Paged<>(content, count.getSingleResult());
    }

    /** 최신순 상위 {@code limit} 건 — 집계가 읽을 범위. 그 너머가 있는지는 {@link #count} 로 안다. */
    public List<Workflow> findRecent(Condition condition, int limit) {
        Map<String, Object> params = new LinkedHashMap<>();
        TypedQuery<Workflow> query = entityManager.createQuery(
                "SELECT w FROM Workflow w" + where(condition, params) + " ORDER BY w.workflowStart DESC",
                Workflow.class);
        params.forEach(query::setParameter);
        return query.setMaxResults(limit).getResultList();
    }

    public long count(Condition condition) {
        Map<String, Object> params = new LinkedHashMap<>();
        TypedQuery<Long> count = entityManager.createQuery(
                "SELECT COUNT(w) FROM Workflow w" + where(condition, params), Long.class);
        params.forEach(count::setParameter);
        return count.getSingleResult();
    }

    /**
     * 계정 하나의 질문 수. {@code answered} 는 그중 분석 근거 기록이 남은 것(SQL 로 답한 turn), {@code errors} 는
     * 오류로 끝난 것이다. 나머지는 SQL 없이 끝났거나(설명만·관련 없음·실행 실패) 아직 진행 중인 질문이다.
     */
    public record QuestionCount(String userId, long questions, long answered, long errors) {}

    /**
     * 한 기간에 계정마다 들어온 질문 — 분석 근거 기록이 아니라 발화 행으로 센다. 기록은 SQL 로 답한 turn 에만
     * 남아서 그것만으로는 "얼마나 물었나" 를 셀 수 없다.
     *
     * <p>Universe 는 Trace 와 같은 자(발화가 답한 Universe)로 건다. 많이 물은 계정이 먼저다. 행위자가 없는 발화는 빠진다.
     * 하위 실행(Orchestrator 가 맡긴 질문)은 사람이 친 것이 아니라 세지 않는다 — Anomaly Watch 가 세는 질의와 같은 판정이라, 부모를
     * 실은 MCP turn 은 Trace 목록에서 부모 밑에 붙어도 여기서는 질문이다.
     * 질문이 맡긴 하위 실행에 기록이 남았으면 그 질문은 SQL 로 답한 것이다.
     *
     * @param userId  정확히 그 id 하나. 비우면 전체
     * @param channel {@link #appendChannel}
     */
    public List<QuestionCount> countQuestions(TraceScope scope, LocalDate from, LocalDate to, String userId,
                                              String channel) {
        Map<String, Object> params = new LinkedHashMap<>();
        StringBuilder where = new StringBuilder(" WHERE w.userId IS NOT NULL AND ")
                .append(WorkflowRepository.TOP_LEVEL);
        appendChannel(where, params, channel);
        TraceQueryRepository.appendWorkflowUniverse(where, params, "w", scope);
        if (userId != null && !userId.isBlank()) {
            where.append(" AND w.userId = :userIdExact");
            params.put("userIdExact", userId.trim());
        }
        appendPeriod(where, params, from, to);

        TypedQuery<Object[]> byStatus = entityManager.createQuery(
                "SELECT w.userId, w.workflowStatus, COUNT(w) FROM Workflow w" + where
                        + " GROUP BY w.userId, w.workflowStatus", Object[].class);
        params.forEach(byStatus::setParameter);
        Map<String, long[]> counts = new LinkedHashMap<>();
        for (Object[] row : byStatus.getResultList()) {
            long[] c = counts.computeIfAbsent((String) row[0], k -> new long[3]);
            long n = (Long) row[2];
            c[0] += n;
            if (row[1] == WorkflowStatus.error) {
                c[2] += n;
            }
        }

        // 맡긴 하위 실행은 질문보다 늦게 시작한다 — 기간의 시작으로 하위 쪽을 줄여 둔다
        String childFrom = from == null ? "" : " AND c.workflowStart >= :fromAt";
        TypedQuery<Object[]> answered = entityManager.createQuery(
                "SELECT w.userId, COUNT(w) FROM Workflow w" + where
                        + " AND (" + tagged("w.workflowId", "ts", null)
                        + " OR w.workflowId IN (SELECT c.parentWorkflowId FROM Workflow c"
                        + " WHERE c.parentWorkflowId IS NOT NULL" + childFrom
                        + " AND " + tagged("c.workflowId", "ck", null) + "))"
                        + " GROUP BY w.userId", Object[].class);
        params.forEach(answered::setParameter);
        for (Object[] row : answered.getResultList()) {
            long[] c = counts.get((String) row[0]);
            if (c != null) {
                c[1] = (Long) row[1];
            }
        }

        List<QuestionCount> out = new ArrayList<>();
        counts.forEach((id, c) -> out.add(new QuestionCount(id, c[0], c[1], c[2])));
        out.sort(Comparator.comparingLong(QuestionCount::questions).reversed()
                .thenComparing(QuestionCount::userId));
        return out;
    }

    /** 발화 하나의 channel — {@link #appendChannel} 이 거는 값과 같은 이름으로 푼다. */
    public static String channelOf(Workflow w) {
        // session 으로 Chat·API 를 가르는 것은 사람이 친 질의(NL2SQL)뿐이다 — Trigger 가 연 turn 도 대화 안에 있지만 Chat 이 아니다.
        String type = w.getWorkflowType();
        if (type != null && !WorkflowType.NL2SQL.equals(type)) {
            return type;
        }
        return w.getSessionId() != null ? AnalysisEvidenceRecorder.CHANNEL_CHAT : WorkflowType.NL2SQL;
    }

    /**
     * channel 은 기록의 tag 가 아니라 발화 행(진입 유형·session 유무)으로 건다 — 질문 수는 기록이 없는 발화까지 세므로
     * 답변 집계도 같은 자로 걸어야 한 화면의 두 수가 같은 것을 센다. 기록의 channel 은 실행 상태의 값이라
     * ({@code TEST}·{@code NL2SQL_RESUME}) 화면이 고르는 진입 유형({@code EVAL} 등)과 맞지 않는다.
     *
     * <ul>
     *   <li>비움 — 거르지 않는다</li>
     *   <li>{@link #CHANNEL_QUESTIONS} — 사용자가 친 질문: 진입 유형이 사람의 질의({@link WorkflowType#USER_QUESTION}, 또는 그 칸이
     *   생기기 전의 행)</li>
     *   <li>{@code CHAT} — 그중 대화(session)에서 온 것, {@code NL2SQL} — 그중 대화 밖(API)에서 온 것</li>
     *   <li>그 밖 — 진입 유형 그대로({@code QUVI_BOT}·{@code EVAL}·{@code BOT_TEST} …)</li>
     * </ul>
     */
    static void appendChannel(StringBuilder where, Map<String, Object> params, String channel) {
        String condition = channelCondition("w", params, channel);
        if (condition != null) {
            where.append(" AND ").append(condition);
        }
    }

    /**
     * 답변(기록)의 channel — 하위 실행의 기록은 그것을 띄운 부모 turn 의 발화 행으로 건다. 하위 실행은 맡긴 쪽 대화에서
     * 같은 계정으로 돌아 제 행으로는 늘 Chat 이라, 제 행으로 걸면 Trigger 가 맡긴 질문도 사용자 질문의 답이 된다.
     * 부모 행이 지워진 하위 실행은 어느 channel 에도 걸리지 않는다 — Trace 목록에서도 서지 않는 행이다.
     */
    private static void appendAnswerChannel(StringBuilder where, Map<String, Object> params, String channel) {
        String own = channelCondition("w", params, channel);
        if (own == null) {
            return;
        }
        where.append(" AND ((").append(topLevel("w")).append(" AND ").append(own).append(")")
                .append(" OR EXISTS (SELECT 1 FROM Workflow p WHERE p.workflowId = w.parentWorkflowId")
                .append(" AND ").append(channelCondition("p", params, channel)).append("))");
    }

    /** 비우면 null. */
    private static String channelCondition(String w, Map<String, Object> params, String channel) {
        String c = channel == null ? "" : WorkflowType.current(channel).trim().toUpperCase(Locale.ROOT);
        if (c.isEmpty()) {
            return null;
        }
        boolean chat = AnalysisEvidenceRecorder.CHANNEL_CHAT.equals(c);
        boolean api = WorkflowType.NL2SQL.equals(c);
        if (CHANNEL_QUESTIONS.equals(c)) {
            params.put("questionTypes", WorkflowType.USER_QUESTION);
            return "(" + w + ".workflowType IS NULL OR " + w + ".workflowType IN :questionTypes)";
        }
        if (chat || api) {
            params.put("askedType", WorkflowType.NL2SQL);
            String asked = "(" + w + ".workflowType IS NULL OR " + w + ".workflowType = :askedType)";
            return "(" + asked + " AND " + w + ".sessionId " + (chat ? "IS NOT NULL" : "IS NULL") + ")";
        }
        params.put("channelType", c);
        return w + ".workflowType = :channelType";
    }

    /**
     * 최상위 발화 — Trace 목록이 세우는 것과 같은 판정. 부모가 없거나, 부모가 quvi-data 에 없는 값(호출자만 아는 turn)이면 최상위다:
     * 부모 밑에 붙을 곳이 없는 하위를 목록에서 잃지 않는다.
     */
    static String topLevel(String w) {
        return "(" + w + ".parentWorkflowId IS NULL OR NOT EXISTS (SELECT 1 FROM Workflow tp WHERE tp.workflowId = "
                + w + ".parentWorkflowId))";
    }

    private static void appendPeriod(StringBuilder where, Map<String, Object> params, LocalDate from, LocalDate to) {
        if (from != null) {
            where.append(" AND w.workflowStart >= :fromAt");
            params.put("fromAt", from.atStartOfDay());
        }
        if (to != null) {
            where.append(" AND w.workflowStart < :toExclusive");
            params.put("toExclusive", to.plusDays(1).atStartOfDay());
        }
    }

    private static String where(Condition c, Map<String, Object> params) {
        List<String> tags = c.requiredTags() == null ? List.of() : c.requiredTags();
        StringBuilder where = new StringBuilder(" WHERE ");
        if (tags.isEmpty()) {
            where.append(tagged("w.workflowId", "ts", null));
        }
        for (int i = 0; i < tags.size(); i++) {
            String name = "tag" + i;
            where.append(i == 0 ? "" : " AND ").append(tagged("w.workflowId", "ts" + i, name));
            params.put(name, tags.get(i));
        }
        if (c.excludedTag() != null) {
            where.append(" AND NOT ").append(tagged("w.workflowId", "tx", "excludedTag"));
            params.put("excludedTag", c.excludedTag());
        }
        if (c.userId() != null && !c.userId().isBlank() && c.exactUser()) {
            where.append(" AND w.userId = :userIdExact");
            params.put("userIdExact", c.userId().trim());
        } else if (c.userId() != null && !c.userId().isBlank()) {
            where.append(" AND LOWER(w.userId) LIKE :userIdPattern").append(LikePatterns.ESCAPE);
            params.put("userIdPattern", LikePatterns.containsLower(c.userId()));
        }
        appendAnswerChannel(where, params, c.channel());
        TraceQueryRepository.appendWorkflowUniverse(where, params, "w", c.scope());
        appendPeriod(where, params, c.from(), c.to());
        return where.toString();
    }

    /** turn 에 tag 가 있다 — {@code tagParam} 이 있으면 그 tag 가. */
    private static String tagged(String idPath, String alias, String tagParam) {
        return "EXISTS (SELECT 1 FROM AnalysisEvidenceTag " + alias + " WHERE " + alias + ".workflowId = " + idPath
                + (tagParam == null ? "" : " AND " + alias + ".tag = :" + tagParam) + ")";
    }
}
