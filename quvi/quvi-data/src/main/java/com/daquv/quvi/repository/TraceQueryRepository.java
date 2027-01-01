package com.daquv.quvi.repository;

import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.entity.SignalPolarity;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceReadService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceRecorder;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.util.LikePatterns;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 운영자 콘솔 발화 이력의 필터 질의. session 축과 발화 축 두 개뿐이고 걸 수 있는 절도 이름이 있는
 * 몇 개뿐이라, 필요한 절만 이어 붙이고 값은 전부 named parameter 로 넘긴다.
 *
 * <p><b>왜 한 문장에 {@code (:p IS NULL OR ...)} 로 몰지 않는가.</b> 질문 검색은
 * {@code LOWER(...) LIKE} 를 타는데, 이 자리에 안 쓰이는 파라미터가 null 로 bind 되면
 * PostgreSQL 이 타입을 추정하지 못해 {@code lower(bytea) does not exist} 로 터진다. 안 걸린 절은
 * 문장에 아예 없어야 안전하다.
 *
 * <p>계약: {@link TraceScope#isAll()} 이면 <b>Universe 로 거르지 않는다</b>. 거르되 Universe 를 모르는
 * 경우(=공집합)는 호출자가 질의 전에 끊는다 — 여기서 두 뜻을 한 값에 담으면 "모르면 전부"로 샌다.
 */
@Repository
public class TraceQueryRepository {

    /** session 의 첫 질문이 사는 자리. */
    private static final String SESSION_QUESTION_FIELD = "sessionQuestion";

    /**
     * 사용자가 우리 문장을 <b>고쳐서</b> 가져간 사건들 — 신고보다 먼저 오는 부정 신호다.
     * 부호가 음수이면서 사용자의 일에서 부수적으로 남은 것이 그 둘뿐이라 {@link SignalKind} 에서 유도한다.
     */
    private static final List<SignalKind> EDITED_KINDS = Arrays.stream(SignalKind.values())
            .filter(k -> k.polarity() == SignalPolarity.NEGATIVE && k.selfBorne())
            .toList();

    public static final ListSort<ListSort.Property> SESSION_SORT = ListSort.of("time", Sort.Direction.DESC, Map.of(
            "time", ListSort.Property.of("sessionStart"),
            "ended", ListSort.Property.nullable("sessionEnd"),
            "user", ListSort.Property.of("userId"),
            "status", ListSort.Property.of("sessionStatus")));

    // 소요 시간 열은 없다 — 두 시각의 차를 정렬 키로 쓰는 식이 DBMS 마다 다르다.
    public static final ListSort<ListSort.Property> WORKFLOW_SORT = ListSort.of("time", Sort.Direction.DESC, Map.of(
            "time", ListSort.Property.of("workflowStart"),
            "ended", ListSort.Property.nullable("workflowEnd"),
            "user", ListSort.Property.nullable("userId"),
            "type", ListSort.Property.nullable("workflowType"),
            "status", ListSort.Property.nullable("workflowStatus")));

    @PersistenceContext
    private EntityManager entityManager;

    public Paged<Session> findSessions(TraceFilter filter, TraceScope scope, int page, int size) {
        return findSessions(filter, scope, SESSION_SORT.defaults(), page, size);
    }

    public Paged<Session> findSessions(TraceFilter filter, TraceScope scope,
                                       ListSort.Resolved<ListSort.Property> sort, int page, int size) {
        Map<String, Object> params = new LinkedHashMap<>();
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");

        if (filter.hasUserId()) {
            where.append(" AND LOWER(s.userId) LIKE :userIdPattern").append(LikePatterns.ESCAPE);
            params.put("userIdPattern", LikePatterns.containsLower(filter.userId()));
        }
        appendSessionUniverse(where, params, scope);
        if (filter.hasQuestion()) {
            // 첫 질문은 session 을 연 Universe 의 것이다 — 옮겨 온 쪽 목록에 서는 session 이 그 질문으로 찾히면 안 된다.
            // sessionId 로는 찾혀야 하므로 질문 쪽에만 건다.
            StringBuilder openedIn = new StringBuilder();
            appendSessionOpenedIn(openedIn, params, scope);
            appendQuestion(where, params, "s.sessionId",
                    TextStoreEntityType.SESSION, SESSION_QUESTION_FIELD, filter.question(), openedIn);
        }
        if (filter.startFrom() != null) {
            where.append(" AND s.sessionStart >= :startFrom");
            params.put("startFrom", filter.startFrom());
        }
        if (filter.startTo() != null) {
            where.append(" AND s.sessionStart <= :startTo");
            params.put("startTo", filter.startTo());
        }
        SessionStatus status = parseSessionStatus(filter.status());
        if (status != null) {
            where.append(" AND s.sessionStatus = :status");
            params.put("status", status);
        }

        return page(Session.class,
                "SELECT s FROM Session s" + where + ListSort.orderBy(sort, "s", "sessionId"),
                "SELECT COUNT(s) FROM Session s" + where,
                params, page, size);
    }

    public Paged<Workflow> findWorkflows(TraceFilter filter, TraceScope scope, int page, int size) {
        return findWorkflows(filter, scope, WORKFLOW_SORT.defaults(), page, size);
    }

    public Paged<Workflow> findWorkflows(TraceFilter filter, TraceScope scope,
                                         ListSort.Resolved<ListSort.Property> sort, int page, int size) {
        Map<String, Object> params = new LinkedHashMap<>();
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");

        if (filter.hasUserId() && filter.exactUser()) {
            where.append(" AND w.userId = :userIdExact");
            params.put("userIdExact", filter.userId().trim());
        } else if (filter.hasUserId()) {
            where.append(" AND LOWER(w.userId) LIKE :userIdPattern").append(LikePatterns.ESCAPE);
            params.put("userIdPattern", LikePatterns.containsLower(filter.userId()));
        }
        appendWorkflowUniverse(where, params, "w", scope);
        // 하위 발화는 목록에 따로 서지 않고 부모 밑에 붙는다 — 부모 기록이 없는 발화만 최상위다.
        where.append(" AND ").append(AnalysisEvidenceQueryRepository.topLevel("w"));
        if (filter.hasChannel()) {
            AnalysisEvidenceQueryRepository.appendChannel(where, params, filter.channel());
        }
        if (filter.hasGroup()) {
            // 모아 보기의 한 묶음 — 기록의 tag 로 건다. 묶음 키가 생기기 전의 기록에는 tag 가 없다.
            // 맡긴 질문의 기록은 하위 실행에 남고 부모에는 없다 — 모아 보기는 그것을 부모의 질문으로 세므로 여기서도 부모로 찾는다
            where.append(" AND ").append(anyOf(
                    recordTagged("w", "gt", "= :groupTag"),
                    "w.workflowId IN (SELECT gs.parentWorkflowId FROM Workflow gs"
                            + " WHERE gs.parentWorkflowId IS NOT NULL AND "
                            + recordTaggedOn("gs.workflowId", "gc", "= :groupTag") + ")"));
            params.put("groupTag", AnalysisEvidenceRecorder.groupTag(filter.group().trim()));
        }
        if (filter.hasEvidenceItem()) {
            // 기록 시점의 tag 로 건다 — 이름을 바꾸거나 지운 항목도 옛 이름으로 찾힌다. 맡긴 질문의 기록은 하위 실행에 남으므로
            // 묶음처럼 부모로도 찾는다. turn 은 tag 쪽(tag 색인)에서 모은다 — 창 없이 "쓰인 적이 있나" 를 묻는 조건이다
            appendEvidenceItemParams(params, filter.evidenceItem());
            where.append(" AND ").append(anyOf(
                    "w.workflowId IN (" + evidenceItemRuns(filter.evidenceItem(), "ei1", "eu1") + ")",
                    "w.workflowId IN (SELECT es.parentWorkflowId FROM Workflow es WHERE es.parentWorkflowId IS NOT NULL"
                            + " AND es.workflowId IN (" + evidenceItemRuns(filter.evidenceItem(), "ei2", "eu2") + "))"));
        }
        if (filter.hasSessionId()) {
            where.append(" AND w.sessionId = :sessionId");
            params.put("sessionId", filter.sessionId().trim());
        }
        if (filter.hasAnalysisIntents()) {
            // 판정하지 않은 turn 은 칸이 비어 어떤 값에도 잡히지 않는다
            where.append(" AND w.analysisIntent IN (:analysisIntents)");
            params.put("analysisIntents", filter.analysisIntents());
        }
        if (filter.hasQuestion()) {
            appendQuestion(where, params, "w.workflowId",
                    TextStoreEntityType.WORKFLOW, WorkflowService.INPUT_QUESTION_FIELD, filter.question(), "");
        }
        if (filter.startFrom() != null) {
            where.append(" AND w.workflowStart >= :startFrom");
            params.put("startFrom", filter.startFrom());
        }
        if (filter.startTo() != null) {
            where.append(" AND w.workflowStart <= :startTo");
            params.put("startTo", filter.startTo());
        }
        WorkflowStatus status = parseWorkflowStatus(filter.status());
        if (status != null) {
            where.append(" AND w.workflowStatus = :status");
            params.put("status", status);
        }
        if (filter.hasWorkflowType()) {
            where.append(" AND w.workflowType = :workflowType");
            params.put("workflowType", filter.workflowType());
        } else {
            // Support Call 은 질문 한 건이 아니라 turn 줄로 서지 않는다 — type 으로 직접 고르는 길은 agent 의 목록뿐이다.
            where.append(" AND (w.workflowType IS NULL OR w.workflowType <> :supportCallType)");
            params.put("supportCallType", WorkflowType.SUPPORT_CALL);
        }
        if (filter.hasSignal()) {
            appendSignal(where, params);
        }

        return page(Workflow.class,
                "SELECT w FROM Workflow w" + where + ListSort.orderBy(sort, "w", "workflowId"),
                "SELECT COUNT(w) FROM Workflow w" + where,
                params, page, size);
    }

    // ── 요약 건수 ──

    /**
     * 한 시간 창의 발화 수. 목록을 거르지 않고 그 위에 얹는 숫자라 행을 읽지 않는다.
     *
     * @param status null 이면 상태로 거르지 않는다
     * @param onlySignals true 면 재검토 표식이 붙은 것만
     */
    public long countSince(LocalDateTime from, TraceScope scope, WorkflowStatus status,
                           boolean onlySignals) {
        Map<String, Object> params = new LinkedHashMap<>();
        String conditions = countConditions(params, from, scope, status, onlySignals);
        TypedQuery<Long> query = entityManager.createQuery(
                "SELECT COUNT(w) FROM Workflow w WHERE " + conditions, Long.class);
        params.forEach(query::setParameter);
        return query.getSingleResult();
    }

    private String countConditions(Map<String, Object> params, LocalDateTime from,
                                   TraceScope scope, WorkflowStatus status, boolean onlySignals) {
        StringBuilder where = new StringBuilder("w.workflowStart >= :from");
        params.put("from", from);
        where.append(" AND (w.workflowType IS NULL OR w.workflowType <> :supportCallType)");
        params.put("supportCallType", WorkflowType.SUPPORT_CALL);
        appendWorkflowUniverse(where, params, "w", scope);
        if (status != null) {
            where.append(" AND w.workflowStatus = :status");
            params.put("status", status);
        }
        if (onlySignals) {
            appendSignal(where, params);
        }
        return where.toString();
    }

    /**
     * 재검토 표식이 붙은 발화만 남긴다. 표식은 두 군데서 온다 — 턴 종단에 굳힌 것과, 그 뒤에
     * {@code SignalEvent} 로 도착한 편집 신호. <b>둘 중 하나라도</b> 있으면 걸려야 한다: 한쪽만 보면 "사용자가
     * 고쳐 저장한 답" 이 필터에서 통째로 빠진다.
     *
     * <p>굳힌 쪽은 표식이 없으면 값을 쓰지 않으므로 값이 있는지만 본다 (빈 문자열이 없다).
     */
    private void appendSignal(StringBuilder where, Map<String, Object> params) {
        where.append(" AND (w.signals IS NOT NULL")
             .append(" OR EXISTS (SELECT 1 FROM SignalEvent fe WHERE fe.workflowId = w.workflowId")
             .append(" AND fe.kind IN :editedKinds))");
        params.put("editedKinds", EDITED_KINDS);
    }

    /**
     * 그 Universe 에서 답한 발화만 남긴다 — 행위자의 지금 배정이 아니라 발화 행에 적힌 Universe 로 건다. 배정은
     * 옮겨질 수 있어, 배정으로 걸면 옮긴 계정의 지난 발화가 옛 Universe 에서 사라지고 새 Universe 로 따라간다.
     *
     * <p>v2.16.0 이전 행은 Universe 가 비어 있다. 그 행은 남은 기록에서 답한 Universe 를 찾는다 — session 의
     * Universe(session 을 열 때 적힌 것), 없으면(sessionless 진입) 분석 근거 기록의 Universe tag(SQL 로 답한
     * turn), 그것도 없으면 행위자의 지금 배정. 고칠 수 없는 과거를 추측으로 채우지 않고, 읽을 때마다 같은 답이
     * 나오는 자리로 떨어뜨린다.
     *
     * <p>비어 있는 행의 갈래는 {@code universe_id IS NULL} 아래에만 있어, 그 행이 없는 기간에는 하위 질의가 돌
     * 행이 없다. {@link AnalysisEvidenceQueryRepository} 의 질문 수·답변 집계도 이 자로 건다.
     */
    static void appendWorkflowUniverse(StringBuilder where, Map<String, Object> params,
                                       String workflowAlias, TraceScope scope) {
        if (scope == null || scope.isAll()) {
            return;
        }
        where.append(" AND ").append(workflowUniverse(workflowAlias, scope));
        putWorkflowUniverseParams(params, scope);
    }

    private static void putWorkflowUniverseParams(Map<String, Object> params, TraceScope scope) {
        params.put("universeId", scope.universeId());
        params.put("universeTag", AnalysisEvidenceRecorder.universeTag(scope.universeId()));
        params.put("anyUniverseTag", AnalysisEvidenceRecorder.anyUniverseTagPattern());
    }

    private static String workflowUniverse(String w, TraceScope scope) {
        String bySession = "EXISTS (SELECT 1 FROM Session us1 WHERE us1.sessionId = " + w
                + ".sessionId AND us1.universeId = :universeId)";
        String byRecord = anyOf(
                recordTagged(w, "ut1", "= :universeTag"),
                allOf("NOT " + recordTagged(w, "ut2", "LIKE :anyUniverseTag"), actorUniverse(scope, w + ".userId")));
        return anyOf(
                w + ".universeId = :universeId",
                allOf(w + ".universeId IS NULL", anyOf(bySession, allOf(noSessionUniverse(w, "us2"), byRecord))));
    }

    /** 발화가 든 session 에 Universe 가 적혀 있지 않다(session 이 없는 진입 포함). */
    private static String noSessionUniverse(String w, String alias) {
        return "NOT EXISTS (SELECT 1 FROM Session " + alias + " WHERE " + alias + ".sessionId = " + w
                + ".sessionId AND " + alias + ".universeId IS NOT NULL)";
    }

    private static void appendEvidenceItemParams(Map<String, Object> params, TraceFilter.EvidenceItem item) {
        String key = item.key() == null ? "" : item.key();
        String tag = AnalysisEvidenceRecorder.KIND_TABLE.equals(item.kind())
                ? AnalysisEvidenceRecorder.modelTag(key)
                : AnalysisEvidenceRecorder.fragmentTag(item.kind(), key);
        // 질의가 쓰는 이름만 싣는다 — 쓰지 않는 이름이 실리면 JPA 가 거절한다
        if (!AnalysisEvidenceReadService.STAGE_USED.equals(item.stage())) {
            params.put("itemTag", tag);
        }
        if (item.stage() != null) {
            params.put("itemUsedTag", tag + ":" + AnalysisEvidenceRecorder.FLAG_USED);
        }
    }

    /**
     * 그 항목이 기록에 남은 실행의 id. tag 는 turn 단위라 "후보로만" 은 그 turn 의 어느 SQL 도 쓰지 않은 것이다 — 쓴 SQL 과
     * 후보로만 둔 SQL 이 한 turn 에 같이 있으면 쓴 쪽으로 센다.
     */
    private static String evidenceItemRuns(TraceFilter.EvidenceItem item, String alias, String usedAlias) {
        if (AnalysisEvidenceReadService.STAGE_USED.equals(item.stage())) {
            return "SELECT " + alias + ".workflowId FROM AnalysisEvidenceTag " + alias + " WHERE " + alias
                    + ".tag = :itemUsedTag";
        }
        String runs = "SELECT " + alias + ".workflowId FROM AnalysisEvidenceTag " + alias + " WHERE " + alias
                + ".tag = :itemTag";
        if (AnalysisEvidenceReadService.STAGE_CANDIDATE.equals(item.stage())) {
            runs += " AND NOT " + recordTaggedOn(alias + ".workflowId", usedAlias, "= :itemUsedTag");
        }
        return runs;
    }

    /** 분석 근거 기록의 tag 하나가 {@code match}({@code = :p}·{@code LIKE :p})에 걸린다. */
    private static String recordTagged(String w, String alias, String match) {
        return recordTaggedOn(w + ".workflowId", alias, match);
    }

    private static String recordTaggedOn(String idPath, String alias, String match) {
        return "EXISTS (SELECT 1 FROM AnalysisEvidenceTag " + alias + " WHERE " + alias + ".workflowId = " + idPath
                + " AND " + alias + ".tag " + match + ")";
    }

    // 조각마다 제 괄호를 스스로 닫는다 — 열린 괄호를 다른 helper 너머에서 몰아 닫으면, 절 하나가 늘거나 갈래가
    // 바뀔 때 짝이 틀어져도 컴파일은 되고 AND/OR 우선순위가 바뀐 Universe 필터로 런타임에서야 드러난다.
    private static String anyOf(String... terms) {
        return "(" + String.join(" OR ", terms) + ")";
    }

    private static String allOf(String... terms) {
        return "(" + String.join(" AND ", terms) + ")";
    }

    /**
     * session 은 열 때 적힌 Universe 로 건다(그것이 빈 행만 행위자의 지금 배정으로 푼다). 그 Universe 에서 답한 발화가
     * 하나라도 든 session 도 남긴다 — 대화 도중 배정이 옮겨지면 한 session 의 발화가 두 Universe 에 걸치고, 옮겨 간
     * 쪽 운영자는 발화 목록에서 보는 발화의 session 을 session 목록에서도 찾아야 한다. 상세는 자기 Universe 의 발화만
     * 보인다(TraceReadService).
     */
    private static void appendSessionUniverse(StringBuilder where, Map<String, Object> params, TraceScope scope) {
        if (scope == null || scope.isAll()) {
            return;
        }
        // 발화 쪽은 발화 목록·상세와 같은 자(workflowUniverse)로 푼다 — 적힌 Universe 만 보면 Universe 가 빈 옛 발화를
        // 발화 목록에서는 보고 상세도 여는 운영자가, 그 session 을 session 목록에서 못 찾는다.
        where.append(" AND ").append(anyOf(
                openedIn(scope),
                "EXISTS (SELECT 1 FROM Workflow sw WHERE sw.sessionId = s.sessionId AND "
                        + workflowUniverse("sw", scope) + ")"));
        putWorkflowUniverseParams(params, scope);
    }

    private static void appendSessionOpenedIn(StringBuilder where, Map<String, Object> params, TraceScope scope) {
        if (scope == null || scope.isAll()) {
            return;
        }
        where.append(" AND ").append(openedIn(scope));
        params.put("universeId", scope.universeId());
    }

    /** session 을 연 Universe 가 이 Universe 인지 — 적힌 Universe, 빈 옛 행은 행위자의 지금 배정. */
    private static String openedIn(TraceScope scope) {
        return anyOf("s.universeId = :universeId", allOf("s.universeId IS NULL", actorUniverse(scope, "s.userId")));
    }

    /**
     * 행위자의 지금 배정 — Universe 가 적히지 않은 옛 행만 이 자로 떨어진다.
     *
     * <p>배포 기본 Universe 를 보는 사람에게는 <b>배정이 빈 행위자</b>의 것도 이 Universe 의 것이다 — 행위자의 Universe 는
     * "배정된 것, 없으면 배포 기본" 으로 풀리므로(§{@code TraceScope}), 배정만 보면 요청자와 대상이 서로 다른
     * 자를 쓰게 된다. 등록조차 안 된 행위자(API key + 미등록 사용자)도 같은 자리에 선다.
     */
    private static String actorUniverse(TraceScope scope, String userIdPath) {
        String assigned = userIdPath + " IN (SELECT u.userId FROM User u WHERE u.universeId = :universeId)";
        if (!scope.includesUnassigned()) {
            return anyOf(assigned);
        }
        return anyOf(assigned, "NOT EXISTS (SELECT 1 FROM User u2 WHERE u2.userId = " + userIdPath
                + " AND u2.universeId IS NOT NULL)");
    }

    /**
     * 질문은 행이 아니라 분할 텍스트 저장소에 있어 EXISTS 로 건다. 검색어가 행의 id(workflowId·sessionId) 앞부분과 맞아도
     * 잡는다 — 오류 문구·로그에서 본 ID 를 그대로 붙여 넣어 찾는 길이다.
     *
     * <p>함정: 본문이 4000자 단위로 잘려 있어 chunk 경계를 가로지르는 검색어는 안 잡힌다.
     * 첫 질문은 사실상 한 조각이라 실제로는 무해하다. id 는 대소문자를 가르는 앞부분 일치다 — PK index 를 타도록
     * LOWER 를 씌우지 않는다.
     *
     * @param questionOnly 질문 쪽에만 덧붙는 {@code AND ...} 절(없으면 빈 문자열) — id 일치는 이 절에 묶이지 않는다
     */
    private void appendQuestion(StringBuilder where, Map<String, Object> params, String idPath,
                                TextStoreEntityType entityType, String fieldName, String question,
                                CharSequence questionOnly) {
        where.append(" AND (").append(idPath).append(" LIKE :questionIdPrefix").append(LikePatterns.ESCAPE)
             .append(" OR (EXISTS (SELECT 1 FROM TextStore ts WHERE ts.entityType = :questionType")
             .append(" AND ts.fieldName = :questionField AND ts.entityId = ").append(idPath)
             .append(" AND LOWER(ts.content) LIKE :questionPattern").append(LikePatterns.ESCAPE).append(")")
             .append(questionOnly).append("))");
        params.put("questionIdPrefix", LikePatterns.startsWith(question));
        params.put("questionType", entityType.code());
        params.put("questionField", fieldName);
        params.put("questionPattern", LikePatterns.containsLower(question));
    }

    private <T> Paged<T> page(Class<T> type, String jpql, String countJpql,
                              Map<String, Object> params, int page, int size) {
        TypedQuery<T> query = entityManager.createQuery(jpql, type);
        TypedQuery<Long> count = entityManager.createQuery(countJpql, Long.class);
        params.forEach((name, value) -> {
            query.setParameter(name, value);
            count.setParameter(name, value);
        });
        List<T> content = query
                .setFirstResult(PageBounds.offset(page, size))
                .setMaxResults(size)
                .getResultList();
        return new Paged<>(content, count.getSingleResult());
    }

    /** 어느 축의 상태값도 아닌 문자열은 걸지 않는다 — 옛 링크가 목록을 비우지 않게. */
    private static SessionStatus parseSessionStatus(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try { return SessionStatus.valueOf(raw); } catch (IllegalArgumentException e) { return null; }
    }

    private static WorkflowStatus parseWorkflowStatus(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try { return WorkflowStatus.valueOf(raw); } catch (IllegalArgumentException e) { return null; }
    }

    public record Paged<T>(List<T> content, long total) {}
}
