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
import com.daquv.quviagent.store.RoomStore.Kind;

import lombok.extern.slf4j.Slf4j;

/**
 * 사람의 방에서 보관 기간이 지난 말을 파일과 함께 지운다. 기간은 방의 종류마다 다르고, 0 이하면 그 종류는 지우지 않는다 — 기본이 영구
 * 보관이다.
 *
 * <p>invariant: 지우는 단위는 말(Workflow) 하나이고 보낸 때부터 센다 — 활발한 방에서도 오래된 말만 사라진다. AI 대화와 방의 일(초대·
 * 나감)은 건드리지 않는다. 방마다 마지막 줄은 글만 지우고 남긴다 — {@code workflow_seq} 는 최대값에서 이어 세므로, 줄이 사라지면 다음
 * 말이 이미 읽은 번호를 다시 받아 안 읽음이 되지 않는다. 사건도 남긴다 — 글이 없는 번호뿐이고, 지우면 붙어 있던 스트림의 순번이 어긋난다.
 */
@Slf4j
public final class RoomRetention implements Sweeper {

    static final String ACTOR = "room-retention";

    /** 방의 파일을 지우는 곳 — 이미 없으면 아무 일도 하지 않는다. */
    @FunctionalInterface
    public interface FileBytes {
        void delete(String roomId, String fileId);
    }

    /** 방 종류의 보관 일수 — 부르는 때마다 읽는다. 0 이하면 지우지 않는다. */
    @FunctionalInterface
    public interface Days {
        int days(Kind kind);
    }

    private static final int WORDS_PER_TX = 50;
    private static final Duration WORK_BUDGET = Duration.ofSeconds(60);
    // 올리고 보내지 않은 파일이 남는 때.
    private static final Duration UNSENT = Duration.ofDays(1);

    private final EntityManager em;
    private final RoomStore rooms;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Days days;
    private final FileBytes bytes;
    private final Duration interval;
    private volatile Instant nextRunAt;

    RoomRetention(EntityManager em, RoomStore rooms, AuditLog audit, PlatformTransactionManager transactionManager,
                  Clock clock, Days days, FileBytes bytes, Duration interval, Duration initialDelay) {
        this.em = em;
        this.rooms = rooms;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.days = days;
        this.bytes = bytes;
        this.interval = interval;
        this.nextRunAt = clock.instant().plus(initialDelay);
    }

    @Override
    public String name() {
        return "room-retention";
    }

    // 끊긴 턴을 먼저 끝낸 뒤(workflow) 본다 — 도는 턴은 지우지 않는다.
    @Override
    public int order() {
        return 31;
    }

    @Override
    public int sweep() {
        Instant now = clock.instant();
        if (now.isBefore(nextRunAt)) {
            return 0;
        }
        nextRunAt = now.plus(interval);
        int cleared = clearUnsent(now.minus(UNSENT));
        for (Kind kind : Kind.KNOWN) {
            int period = days.days(kind);
            if (period > 0) {
                cleared += purge(kind, now.minus(Duration.ofDays(period)));
            }
        }
        return cleared;
    }

    int clearUnsent(Instant before) {
        List<RoomStore.StoredFile> unsent = rooms.unsentFiles(before, 1000);
        // 바이트가 먼저다 — 사이에 멈추면 줄이 남아 다음 주기가 다시 한다.
        unsent.forEach(f -> bytes.delete(f.roomId(), f.id()));
        rooms.forgetFiles(unsent.stream().map(RoomStore.StoredFile::id).toList());
        return unsent.size();
    }

    /** @return 지운 말 수. 지운 것이 있으면 Audit Log 에 한 줄 남긴다 */
    int purge(Kind kind, Instant cutoffAt) {
        LocalDateTime cutoff = LocalDateTime.ofInstant(cutoffAt, ZoneOffset.UTC);
        long deadline = System.nanoTime() + WORK_BUDGET.toNanos();
        int purged = 0;
        String after = null;
        try {
            while (System.nanoTime() - deadline < 0) {
                List<String> words = wordsAfter(kind, cutoff, after);
                if (words.isEmpty()) {
                    break;
                }
                after = words.get(words.size() - 1);
                try {
                    erase(words);
                    purged += words.size();
                } catch (RuntimeException e) {
                    log.warn("[room-retention] 방의 말 정리 실패(다음 주기 재시도): {}", e.toString());
                }
            }
        } finally {
            if (purged > 0) {
                log.info("[room-retention] {} 방의 말 {}건 삭제 (기준: {} 이전)", kind.wire(), purged, cutoff);
                audit.record(new AuditEntry(clock.instant(), null, null, ACTOR, AuditEntry.Action.CONVERSATION_PURGE,
                        "rooms:" + kind.wire() + ".messages:" + purged, null, "before:" + cutoffAt, null, null));
            }
        }
        return purged;
    }

    // 첫 쪽에는 앞선 id 조건을 걸지 않는다 — Oracle 은 빈 글을 NULL 로 보아 빈 글과 견준 조건에 아무 줄도 맞지 않는다.
    private List<String> wordsAfter(Kind kind, LocalDateTime cutoff, String after) {
        return tx.execute(s -> {
            TypedQuery<String> page = em.createQuery("SELECT w.workflowId FROM QuringWorkflow w, QuringSession s"
                    + " WHERE s.sessionId = w.sessionId AND s.roomKind = :kind"
                    + (after == null ? "" : " AND w.workflowId > :after")
                    + " AND w.workflowType IN ('POSTED', 'AGENT') AND w.workflowStatus <> 'running'"
                    + " AND w.workflowStart < :cutoff ORDER BY w.workflowId", String.class)
                    .setParameter("kind", kind.wire()).setParameter("cutoff", cutoff).setMaxResults(WORDS_PER_TX);
            return (after == null ? page : page.setParameter("after", after)).getResultList();
        });
    }

    private void erase(List<String> workflowIds) {
        List<QuringRoomFile> files = tx.execute(s -> em.createQuery(
                "SELECT f FROM QuringRoomFile f WHERE f.workflowId IN :ids", QuringRoomFile.class)
                .setParameter("ids", workflowIds).getResultList());
        files.forEach(f -> bytes.delete(f.getSessionId(), f.getFileId()));
        tx.executeWithoutResult(s -> {
            // 턴에 보탠 말의 자리는 그 턴과 함께 간다. 방으로 좁히는 것은 parent_workflow_id 에 index 가 없어서다.
            List<String> rows = new ArrayList<>(workflowIds);
            rows.addAll(em.createQuery("SELECT j.workflowId FROM QuringWorkflow j WHERE j.workflowType = 'JOINED'"
                            + " AND j.parentWorkflowId IN :ids AND j.sessionId IN (SELECT w.sessionId"
                            + " FROM QuringWorkflow w WHERE w.workflowId IN :ids)", String.class)
                    .setParameter("ids", workflowIds).getResultList());
            em.createQuery("DELETE FROM QuringRoomFile f WHERE f.workflowId IN :ids").setParameter("ids", workflowIds)
                    .executeUpdate();
            for (String owned : List.of("QuringWorkflowToken", "QuringConfirmation")) {
                em.createQuery("DELETE FROM " + owned + " x WHERE x.workflowId IN :ids")
                        .setParameter("ids", workflowIds).executeUpdate();
            }
            List<QuringWorkflow> last = em.createQuery("SELECT w FROM QuringWorkflow w WHERE w.workflowId IN :ids"
                            + " AND w.workflowSeq = (SELECT MAX(l.workflowSeq) FROM QuringWorkflow l"
                            + " WHERE l.sessionId = w.sessionId)", QuringWorkflow.class)
                    .setParameter("ids", rows).getResultList();
            List<QuringWorkflow> kept = last.stream().map(RoomRetention::emptied).toList();
            em.clear();
            ConversationRetention.eraseTurns(em, rows);
            kept.forEach(em::persist);
        });
    }

    // 글 없는 방의 일은 화면에도 찾기에도 서지 않고 안 읽음도 만들지 않는다 — 번호만 지킨다.
    private static QuringWorkflow emptied(QuringWorkflow w) {
        QuringWorkflow kept = QuringWorkflow.builder().workflowId(w.getWorkflowId()).sessionId(w.getSessionId())
                .workflowSeq(w.getWorkflowSeq()).workflowType(DbSessionStore.TYPE_NOTICE)
                .workflowStatus(DbSessionStore.STATUS_COMPLETED).workflowStart(w.getWorkflowStart()).build();
        kept.setWorkflowEnd(w.getWorkflowEnd());
        return kept;
    }
}
