package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.adapter.event.Entry;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.transaction.annotation.Transactional;

/**
 * 운영자가 읽는 턴 기록 — {@code quring_workflow}·{@code quring_node}·{@code quring_generation} 을 질문·답·도구 결과 본문 없이
 * 좌표(누가·언제·어떻게 끝났나·어느 단계에서 무엇이 실패했나)로만 내놓는다. 쓰기는 없다. 시각은 UTC 벽시계다.
 *
 * <p>계약: 부르는 쪽이 System Admin 인지 먼저 정한다 — 이 읽기는 범위를 가리지 않는다(모든 대화의 모든 턴).
 */
public class WorkflowRecords {

    /** 턴이 어떻게든 실패한 것 — 상태가 실패이거나 끝은 났어도 실패 분류를 단 것(모델 없음 안내로 끝난 턴). */
    static final String FAILED_CONDITION = "(w.workflowStatus IN ('failed', 'error') OR w.failureCategory IS NOT NULL)";

    private static final int IN_CHUNK = 500;

    private final EntityManager em;
    private final QuringTexts texts;

    WorkflowRecords(EntityManager em, QuringTextStoreRepository textRepository) {
        this.em = em;
        this.texts = new QuringTexts(textRepository);
    }

    /**
     * @param userId  일으킨 사람의 조각(대소문자 무시) — {@code exactUser} 면 통째로
     * @param status  상태 그대로(running·completed·interrupted·failed·error)
     * @param failed  true 면 실패한 턴만, false 면 실패하지 않은 것만, null 이면 가리지 않는다
     * @param from    시작이 이 시각 이상(포함), null 이면 처음부터
     * @param to      시작이 이 시각 미만, null 이면 끝까지
     */
    public record Filter(String userId, boolean exactUser, String sessionId, String status, String type,
                         Boolean failed, LocalDateTime from, LocalDateTime to) {
    }

    public record Row(String workflowId, String sessionId, int seq, String type, String parentWorkflowId,
                      String userId, String status, LocalDateTime startedAt, LocalDateTime endedAt,
                      String interruptedReason, String failureCategory, Long triggerId, String ownerInstance) {
    }

    public record Page(long total, List<Row> rows) {
    }

    /** 턴의 단계 하나. LLM 호출 단계면 모델·토큰·실패 분류가 붙는다. */
    public record Step(String nodeId, int seq, String name, String status, LocalDateTime startedAt,
                       LocalDateTime endedAt, String model, Integer inputTokens, Integer outputTokens,
                       Integer totalTokens, String callFailure) {
    }

    /** 턴 안에서 일어난 실패 한 건 — 화면에 선 실패 줄과 같은 분류다. 원인 예외의 글은 여기 없다. */
    public record Failure(String side, String source, String reason, Integer status, String nodeId) {
    }

    @Transactional(readOnly = true)
    public Page page(Filter f, boolean ascending, int page, int size) {
        Where w = where(f);
        TypedQuery<Long> count = em.createQuery("SELECT COUNT(w) FROM QuringWorkflow w" + w.sql(), Long.class);
        w.params().forEach(count::setParameter);
        long total = count.getSingleResult();
        String dir = ascending ? " ASC" : " DESC";
        TypedQuery<QuringWorkflow> q = em.createQuery("SELECT w FROM QuringWorkflow w" + w.sql()
                + " ORDER BY w.workflowStart" + dir + ", w.workflowId" + dir, QuringWorkflow.class);
        w.params().forEach(q::setParameter);
        List<Row> rows = q.setFirstResult(page * size).setMaxResults(size).getResultList().stream().map(
                WorkflowRecords::row).toList();
        return new Page(total, rows);
    }

    @Transactional(readOnly = true)
    public long countFailed(LocalDateTime from, LocalDateTime to) {
        Where w = where(new Filter(null, false, null, null, null, true, from, to));
        TypedQuery<Long> q = em.createQuery("SELECT COUNT(w) FROM QuringWorkflow w" + w.sql(), Long.class);
        w.params().forEach(q::setParameter);
        return q.getSingleResult();
    }

    @Transactional(readOnly = true)
    public Optional<Row> find(String workflowId) {
        return Optional.ofNullable(em.find(QuringWorkflow.class, workflowId)).map(WorkflowRecords::row);
    }

    /** 이 턴이 연 하위 턴(서브에이전트) — 열린 순서대로. */
    @Transactional(readOnly = true)
    public List<Row> children(String workflowId) {
        return em.createQuery("SELECT w FROM QuringWorkflow w WHERE w.parentWorkflowId = :id"
                        + " AND w.workflowType <> 'JOINED' ORDER BY w.workflowSeq", QuringWorkflow.class).setParameter("id", workflowId).getResultList().stream()
                .map(WorkflowRecords::row).toList();
    }

    @Transactional(readOnly = true)
    public List<Step> steps(String workflowId) {
        List<QuringNode> nodes = em.createQuery("SELECT n FROM QuringNode n WHERE n.workflowId = :id ORDER BY n.nodeSeq",
                QuringNode.class).setParameter("id", workflowId).getResultList();
        Map<String, QuringGeneration> calls = new HashMap<>();
        List<String> ids = nodes.stream().map(QuringNode::getNodeId).toList();
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            em.createQuery("SELECT g FROM QuringGeneration g WHERE g.nodeId IN :ids", QuringGeneration.class)
                    .setParameter("ids", ids.subList(from, Math.min(from + IN_CHUNK, ids.size()))).getResultList()
                    .forEach(g -> calls.put(g.getNodeId(), g));
        }
        List<Step> steps = new ArrayList<>();
        for (QuringNode n : nodes) {
            QuringGeneration g = calls.get(n.getNodeId());
            steps.add(new Step(n.getNodeId(), n.getNodeSeq(), n.getNodeName(), n.getNodeStatus(), n.getNodeStart(),
                    n.getNodeEnd(), g == null ? null : g.getModel(), g == null ? null : g.getInputTokens(),
                    g == null ? null : g.getOutputTokens(), g == null ? null : g.getTotalTokens(),
                    g == null ? null : g.getFailureCategory()));
        }
        return steps;
    }

    @Transactional(readOnly = true)
    public List<Failure> failures(String workflowId) {
        List<String> ids = em.createQuery("SELECT n.nodeId FROM QuringNode n WHERE n.workflowId = :id AND n.nodeName ="
                + " 'failure' ORDER BY n.nodeSeq", String.class).setParameter("id", workflowId).getResultList();
        Map<String, String> bodies = texts.readMany(QuringTexts.NODE, ids, QuringTexts.BODY);
        List<Failure> out = new ArrayList<>();
        for (String id : ids) {
            String body = bodies.get(id);
            if (body == null) {
                continue;
            }
            try {
                Entry.Failure f = MessageJson.read(body, Entry.Failure.class);
                out.add(new Failure(f.side(), f.source(), f.reason(), f.status(), id));
            } catch (RuntimeException unreadable) {
                // 읽히지 않는 항목 하나가 턴 전체를 못 읽게 하지 않는다.
            }
        }
        return out;
    }

    private static Row row(QuringWorkflow w) {
        return new Row(w.getWorkflowId(), w.getSessionId(), w.getWorkflowSeq(), w.getWorkflowType(),
                w.getParentWorkflowId(), w.getUserId(), w.getWorkflowStatus(), w.getWorkflowStart(),
                w.getWorkflowEnd(), w.getInterruptedReason(), w.getFailureCategory(), w.getTriggerId(),
                w.getOwnerInstance());
    }

    private record Where(String sql, Map<String, Object> params) {
    }

    private static Where where(Filter f) {
        List<String> c = new ArrayList<>();
        Map<String, Object> p = new HashMap<>();
        // 방의 일(초대·나감)은 턴도 말도 아니고, 도는 턴에 보탠 말의 자리는 그 턴의 것이다.
        c.add("w.workflowType NOT IN ('NOTICE', 'JOINED')");
        if (f.userId() != null) {
            if (f.exactUser()) {
                c.add("w.userId = :user");
                p.put("user", f.userId());
            } else {
                c.add("LOWER(w.userId) LIKE :user ESCAPE '!'");
                p.put("user", contains(f.userId()));
            }
        }
        if (f.sessionId() != null) {
            c.add("w.sessionId = :sessionId");
            p.put("sessionId", f.sessionId());
        }
        if (f.status() != null) {
            c.add("w.workflowStatus = :status");
            p.put("status", f.status());
        }
        if (f.type() != null) {
            c.add("w.workflowType = :type");
            p.put("type", f.type());
        }
        if (f.failed() != null) {
            c.add(f.failed() ? FAILED_CONDITION : "NOT " + FAILED_CONDITION);
        }
        if (f.from() != null) {
            c.add("w.workflowStart >= :from");
            p.put("from", f.from());
        }
        if (f.to() != null) {
            c.add("w.workflowStart < :to");
            p.put("to", f.to());
        }
        return new Where(" WHERE " + String.join(" AND ", c), p);
    }

    // 사람이 친 조각의 % _ 가 와일드카드로 읽히지 않게 걷는다.
    private static String contains(String fragment) {
        StringBuilder b = new StringBuilder("%");
        for (char ch : fragment.toLowerCase(Locale.ROOT).toCharArray()) {
            if (ch == '%' || ch == '_' || ch == '!') {
                b.append('!');
            }
            b.append(ch);
        }
        return b.append('%').toString();
    }
}
