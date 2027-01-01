package com.daquv.quviagent.store;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.coordination.Sweeper;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.toolscreen.ToolResultStore;

import lombok.extern.slf4j.Slf4j;

/**
 * 보관 기간이 지난 AI 대화를 DB 에서 통째로 지운다. 기간이 0 이하이면 아무것도 하지 않는다 — 기본이 영구 보관이다.
 *
 * <p>invariant: 지우는 단위는 대화다. 시작·끝, 그 안의 턴·사건·참가자의 시각이 모두 기간 앞에 있고 도는 턴이 없는 대화만 — 턴과
 * 그 아래(Node·LLM 호출·긴 글), 사건, 참가자, 턴 토큰, 확인, 샌드박스 프로필 선택, 대화 자신. 이어지는 대화는 오래된 턴이 있어도
 * 건드리지 않는다. 이 대화를 가리키던 다른 기록(트리거 발화·Audit Log·작업 공간 파일·샌드박스)은 남는다 — 그 기록의 것이다.
 *
 * <p>why: 한 인스턴스만 돈다는 것은 {@code agent-sweep} 의 Lease 가 맡고, 지우는 문장은 나이 조건이라 두 번 돌아도 같다. 한 대화를 턴
 * 묶음마다 커밋하므로 몇 년 쌓인 대화 하나가 트랜잭션을 길게 쥐지 않고, 중간에 멈춘 대화는 다음 주기가 이어서 지운다. 묶음마다 대화가
 * 아직 쉬고 있는지 다시 본다 — 고르는 사이에 사람이 말을 이었으면 그 대화는 그 자리에서 멈춘다.
 */
@Slf4j
public final class ConversationRetention implements Sweeper {

    static final String ACTOR = "conversation-retention";

    /** 보관 일수 — 부르는 때마다 읽는다(화면에서 바꾼 값이 다음 주기에 선다). */
    @FunctionalInterface
    public interface Days {
        int days();
    }

    // quvi-data 의 대화 보관 정리와 같은 값 — 한 트랜잭션이 지우는 턴 수, 한 쪽의 대화 수.
    private static final int TURNS_PER_TX = 50;
    private static final int PAGE = 100;
    // IN 목록 상한(1000) 아래.
    private static final int IN_CHUNK = 500;
    // 한 주기가 쓰는 시간 — agent-sweep 의 Lease(기본 120초)를 넘기지 않는다. 남은 것은 다음 주기가 거둔다.
    private static final Duration WORK_BUDGET = Duration.ofSeconds(60);

    // AI 대화이고 쉬고 있다(사람의 방은 RoomRetention 이 말마다 지운다) — 시작·끝·갱신과 턴·사건·참가자의 시각이 모두 기간 앞이고 도는 턴이 없다.
    private static final String IDLE = "s.roomKind IS NULL AND s.updatedAt < :cutoff AND s.sessionStart < :cutoff"
            + " AND (s.sessionEnd IS NULL OR s.sessionEnd < :cutoff)"
            + " AND NOT EXISTS (SELECT 1 FROM QuringWorkflow w WHERE w.sessionId = s.sessionId AND"
            + " (w.workflowStart >= :cutoff OR w.workflowEnd >= :cutoff OR w.workflowStatus = 'running'))"
            + " AND NOT EXISTS (SELECT 1 FROM QuringEvent e WHERE e.sessionId = s.sessionId AND e.createdAt >= :cutoff)"
            + " AND NOT EXISTS (SELECT 1 FROM QuringSessionMember m WHERE m.sessionId = s.sessionId AND"
            + " (m.joinedAt >= :cutoff OR m.leftAt >= :cutoff))";

    private final EntityManager em;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Days days;
    private final Duration interval;
    // 이 프로세스가 마지막으로 돈 때 — agent-sweep 은 분 단위로 도니 이 정리는 간격을 스스로 둔다. Lease 가 인스턴스를 옮겨 다녀도
    // 간격 하나가 더 걸릴 뿐 지우는 일은 같다.
    private volatile Instant nextRunAt;

    public ConversationRetention(EntityManager em, AuditLog audit, PlatformTransactionManager transactionManager,
                                 Clock clock, Days days, Duration interval, Duration initialDelay) {
        this.em = em;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.days = days;
        this.interval = interval;
        this.nextRunAt = clock.instant().plus(initialDelay);
    }

    @Override
    public String name() {
        return "conversation-retention";
    }

    // 끊긴 턴을 먼저 끝낸 뒤(workflow) 본다 — 주인이 죽어 도는 것으로 남은 턴이 대화를 붙잡지 않게.
    @Override
    public int order() {
        return 30;
    }

    @Override
    public int sweep() {
        int period = days.days();
        Instant now = clock.instant();
        if (period <= 0 || now.isBefore(nextRunAt)) {
            return 0;
        }
        nextRunAt = now.plus(interval);
        return purgeBefore(now.minus(Duration.ofDays(period)), period).sessions();
    }

    record Purged(int sessions, int turns) {
    }

    /** 지운 것이 있으면 그 일을 Audit Log 에 한 줄 남긴다. */
    Purged purgeBefore(Instant cutoffAt, int retentionDays) {
        LocalDateTime cutoff = LocalDateTime.ofInstant(cutoffAt, ZoneOffset.UTC);
        long deadline = System.nanoTime() + WORK_BUDGET.toNanos();
        int sessions = 0;
        int turns = 0;
        try {
            String after = null;
            while (true) {
                List<String> page = idleSessions(cutoff, after);
                if (page.isEmpty()) {
                    break;
                }
                after = page.get(page.size() - 1);
                for (String sessionId : page) {
                    if (System.nanoTime() - deadline > 0) {
                        return new Purged(sessions, turns);
                    }
                    try {
                        int erased = eraseSession(sessionId, cutoff);
                        if (erased >= 0) {
                            sessions++;
                            turns += erased;
                        }
                    } catch (RuntimeException e) {
                        // 한 대화가 막혀도(교착 등) 나머지를 거둔다 — 이 대화는 다음 주기가 다시 한다.
                        log.warn("[conversation-retention] 대화 정리 실패(다음 주기 재시도) — sessionId={}: {}", sessionId,
                                e.getClass().getSimpleName());
                    }
                }
            }
        } finally {
            // 묶음마다 커밋하므로 뒤가 실패해도 앞에서 지운 것은 이미 사라졌다 — 그만큼은 줄을 남긴다.
            if (sessions > 0) {
                log.info("[conversation-retention] 대화 {}건, 턴 {}건 삭제 (기준: {} 이전, {}일)", sessions, turns, cutoff,
                        retentionDays);
                // 항목에는 글칸이 적어 자른 시각을 code 에, 지운 수를 tool 에 이름꼴로 둔다.
                audit.record(new AuditEntry(clock.instant(), null, null, ACTOR, AuditEntry.Action.CONVERSATION_PURGE,
                        "sessions:" + sessions + ".turns:" + turns, null, "before:" + cutoffAt, null, null));
            }
        }
        return new Purged(sessions, turns);
    }

    // 첫 쪽에는 앞선 id 조건을 걸지 않는다 — Oracle 은 빈 글을 NULL 로 보아 빈 글과 견준 조건에 아무 줄도 맞지 않는다.
    private List<String> idleSessions(LocalDateTime cutoff, String after) {
        return tx.execute(s -> {
            TypedQuery<String> page = em.createQuery("SELECT s.sessionId FROM QuringSession s WHERE "
                    + (after == null ? "" : "s.sessionId > :after AND ") + IDLE + " ORDER BY s.sessionId", String.class)
                    .setParameter("cutoff", cutoff).setMaxResults(PAGE);
            return (after == null ? page : page.setParameter("after", after)).getResultList();
        });
    }

    /**
     * @return 지운 턴 수. 지우는 도중 대화가 다시 쓰이기 시작했으면 -1 — 남은 것은 그대로 둔다
     */
    private int eraseSession(String sessionId, LocalDateTime cutoff) {
        List<String> workflows = tx.execute(s -> em.createQuery(
                "SELECT w.workflowId FROM QuringWorkflow w WHERE w.sessionId = :id", String.class)
                .setParameter("id", sessionId).getResultList());
        int erased = 0;
        for (int from = 0; from < workflows.size(); from += TURNS_PER_TX) {
            List<String> chunk = workflows.subList(from, Math.min(from + TURNS_PER_TX, workflows.size()));
            Boolean still = tx.execute(s -> {
                if (!idle(sessionId, cutoff)) {
                    return false;
                }
                eraseTurns(em, chunk);
                return true;
            });
            if (!Boolean.TRUE.equals(still)) {
                return -1;
            }
            erased += chunk.size();
        }
        Boolean done = tx.execute(s -> {
            if (!idle(sessionId, cutoff)) {
                return false;
            }
            // PC call 의 긴 글은 호출 줄보다 먼저 — 줄이 지워지면 그 글을 찾을 열쇠가 없다.
            em.createQuery("DELETE FROM QuringTextStore t WHERE t.entityType = 'pc_call' AND t.entityId IN "
                    + "(SELECT c.callId FROM QuringPcCall c WHERE c.sessionId = :id)").setParameter("id", sessionId).executeUpdate();
            for (String owned : List.of("QuringEvent", "QuringSessionMember", "QuringWorkflowToken", "QuringConfirmation",
                    "QuringSandboxProfileChoice", "QuringSessionPcNet", "QuringPcCall", "QuringSessionRemoteDir",
                    "QuringSessionWait", "QuringPersonCall", "QuringSessionModelUsage")) {
                em.createQuery("DELETE FROM " + owned + " x WHERE x.sessionId = :id")
                        .setParameter("id", sessionId).executeUpdate();
            }
            List<Long> asks = em.createQuery("SELECT a.askId FROM QuringAsk a WHERE a.sessionId = :id", Long.class)
                    .setParameter("id", sessionId).getResultList();
            deleteTexts(em, "ask", asks.stream().map(String::valueOf).toList());
            for (String owned : List.of("QuringAskPerson", "QuringAskStep")) {
                em.createQuery("DELETE FROM " + owned + " x WHERE x.askId IN (SELECT a.askId FROM QuringAsk a"
                        + " WHERE a.sessionId = :id)").setParameter("id", sessionId).executeUpdate();
            }
            em.createQuery("DELETE FROM QuringAsk a WHERE a.sessionId = :id").setParameter("id", sessionId)
                    .executeUpdate();
            em.createQuery("DELETE FROM QuringSessionReport r WHERE r.sessionId = :id OR r.parentSessionId = :id")
                    .setParameter("id", sessionId).executeUpdate();
            em.createQuery("DELETE FROM QuringDefaultChat d WHERE d.sessionId = :id").setParameter("id", sessionId)
                    .executeUpdate();
            deleteTexts(em, SubSessionStore.BRIEF, List.of(sessionId));
            return em.createQuery("DELETE FROM QuringSession x WHERE x.sessionId = :id").setParameter("id", sessionId)
                    .executeUpdate() > 0;
        });
        return Boolean.TRUE.equals(done) ? erased : -1;
    }

    private boolean idle(String sessionId, LocalDateTime cutoff) {
        return !em.createQuery("SELECT s.sessionId FROM QuringSession s WHERE s.sessionId = :id AND " + IDLE,
                String.class).setParameter("id", sessionId).setParameter("cutoff", cutoff).getResultList().isEmpty();
    }

    // 턴 아래부터 — 글은 칸의 키(Workflow·Node·LLM 호출 id)로 따로 있어 그 키를 먼저 모은다.
    static void eraseTurns(EntityManager em, List<String> workflowIds) {
        List<String> nodeIds = new ArrayList<>();
        for (List<String> part : chunks(workflowIds)) {
            nodeIds.addAll(em.createQuery("SELECT n.nodeId FROM QuringNode n WHERE n.workflowId IN :ids", String.class)
                    .setParameter("ids", part).getResultList());
        }
        List<String> resultIds = new ArrayList<>();
        for (List<String> part : chunks(workflowIds)) {
            resultIds.addAll(em.createQuery("SELECT r.resultId FROM QuringToolResult r WHERE r.workflowId IN :ids",
                    String.class).setParameter("ids", part).getResultList());
        }
        deleteTexts(em, ToolResultStore.TEXT, resultIds);
        for (List<String> part : chunks(workflowIds)) {
            em.createQuery("DELETE FROM QuringToolResult r WHERE r.workflowId IN :ids").setParameter("ids", part)
                    .executeUpdate();
        }
        List<String> generationIds = new ArrayList<>();
        for (List<String> part : chunks(nodeIds)) {
            generationIds.addAll(em.createQuery("SELECT g.generationId FROM QuringGeneration g WHERE g.nodeId IN :ids",
                    String.class).setParameter("ids", part).getResultList());
        }
        deleteTexts(em, QuringTexts.GENERATION, generationIds);
        deleteTexts(em, QuringTexts.NODE, nodeIds);
        deleteTexts(em, QuringTexts.WORKFLOW, workflowIds);
        for (List<String> part : chunks(nodeIds)) {
            em.createQuery("DELETE FROM QuringGeneration g WHERE g.nodeId IN :ids").setParameter("ids", part)
                    .executeUpdate();
        }
        for (List<String> part : chunks(workflowIds)) {
            em.createQuery("DELETE FROM QuringMessageReaction r WHERE r.workflowId IN :ids").setParameter("ids", part)
                    .executeUpdate();
            em.createQuery("DELETE FROM QuringNode n WHERE n.workflowId IN :ids").setParameter("ids", part)
                    .executeUpdate();
            em.createQuery("DELETE FROM QuringWorkflow w WHERE w.workflowId IN :ids").setParameter("ids", part)
                    .executeUpdate();
        }
    }

    private static void deleteTexts(EntityManager em, String entityType, List<String> ids) {
        for (List<String> part : chunks(ids)) {
            em.createQuery("DELETE FROM QuringTextStore p WHERE p.entityType = :type AND p.entityId IN :ids")
                    .setParameter("type", entityType).setParameter("ids", part).executeUpdate();
        }
    }

    private static List<List<String>> chunks(List<String> ids) {
        List<List<String>> out = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            out.add(ids.subList(from, Math.min(from + IN_CHUNK, ids.size())));
        }
        return out;
    }
}
