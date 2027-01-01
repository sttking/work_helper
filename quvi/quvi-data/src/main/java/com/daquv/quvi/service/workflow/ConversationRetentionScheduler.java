package com.daquv.quvi.service.workflow;

import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.repository.ChatMessageRepository;
import com.daquv.quvi.chat.service.ChatTextStoreService;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.InquiryPurposeChoiceRepository;
import com.daquv.quvi.repository.InquiryPurposeInquiryRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.scheduler.SliceSweepCycle;
import com.daquv.quvi.service.scheduler.SliceSweepCycle.Stop;
import com.daquv.quvi.util.InListChunks;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 보관 기간이 지난 대화와 질의 trace 를 DB 에서 지운다. 기간이 0 이하이면 아무것도 하지 않는다 — 기본이 영구 보관이다.
 *
 * <p>지우는 단위는 넷이다. (1) <b>대화</b>: 시작·끝과 그 안의 turn·말이 모두 기간 앞에 있는 session 을 통째로 — turn 과 그 아래
 * 기록, 말과 그 본문, session 자신. 이어지는 대화는 오래된 turn 이 있어도 건드리지 않는다. (2) <b>session 없는 질의</b>: direct caller 와
 * session 없이 연 질의의 turn 을 하위까지. (3) <b>조회 줄</b>: 기간 앞에 일어난 ExecuteSql·결과 파일 줄. (4) <b>조회 목적 선택</b>: 기간 앞에 고른 줄 중 남은 turn 도
 * 남은 조회 줄도 가리키지 않는 것.
 *
 * <p>invariant: 사람의 질의(와 Conversation Trigger 의 turn)만 센다. 콘솔 agent·테스트 turn 은 {@link WorkflowPurgeScheduler} 몫이다.
 * 이 turn 을 가리키던 다른 기록(저장한 SQL·신고·탐지·신호)은 남는다 — 그 기록의 것이지 이 정리의 것이 아니다.
 *
 * <p>한 주기는 lease 를 잡은 인스턴스 하나만 돌고, 시간 상한 안에서 turn 단위로 커밋한다. 남은 것은 다음 주기가 이어서 거둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConversationRetentionScheduler {

    // 질의 turn 의 type — null 은 이 칸이 생기기 전의 사람 질의다({@link WorkflowType#isUserQuestion}).
    private static final List<String> SESSIONLESS_TYPES =
            List.of(WorkflowType.NL2SQL, WorkflowType.MCP, WorkflowType.TRIGGER);

    private static final int PAGE = 100;

    // 한 트랜잭션이 지우는 turn 수 — 몇 년 쌓인 대화 하나가 한 트랜잭션을 길게 쥐지 않게.
    private static final int TURNS_PER_TX = 50;

    private static final int CHOICE_SLICE = 500;

    // 시간 상한과 조각 하나를 넉넉히 덮는다. 점유 인스턴스가 죽어도 이 시간 뒤 다른 인스턴스가 인계한다.
    private static final long LEASE_SECONDS = 120;

    private final SessionRepository sessionRepository;
    private final WorkflowRepository workflowRepository;
    private final WorkflowDataEraser eraser;
    private final TextStoreService textStoreService;
    private final InquiryPurposeChoiceRepository choiceRepository;
    private final InquiryPurposeInquiryRepository inquiryRepository;
    // chat 이 꺼진 배포에는 말의 표가 없다 — 그 배포의 대화는 turn 과 session 뿐이다.
    private final ObjectProvider<ChatMessageRepository> chatMessageRepository;
    private final ObjectProvider<ChatTextStoreService> chatTextStoreService;
    private final AuditLogService auditLogService;
    private final SchedulerLockService lockService;
    private final InstanceIdProvider instanceIdProvider;
    private final PlatformTransactionManager transactionManager;

    @Value("${quvi.conversation-retention.days:0}")
    private int retentionDays;

    // 상수가 아닌 것은 test 가 낮추기 때문이다.
    private long slowSliceNanos = SliceSweepCycle.SLOW_SLICE.toNanos();

    @Scheduled(fixedRateString = "${quvi.conversation-retention.interval-ms:3600000}",
            initialDelayString = "${quvi.conversation-retention.initial-delay-ms:600000}")
    public void purgeExpired() {
        if (retentionDays <= 0) {
            return;
        }
        String instance = instanceIdProvider.get();
        if (!lockService.tryAcquire(SchedulerLock.LOCK_CONVERSATION_RETENTION, instance, LEASE_SECONDS)) {
            return; // 다른 instance 가 이번 주기를 돌고 있다.
        }
        try {
            purgeBefore(LocalDateTime.now().minusDays(retentionDays));
        } catch (Exception e) {
            log.error("대화 보관 기간 정리 중 오류 발생", e);
        } finally {
            lockService.release(SchedulerLock.LOCK_CONVERSATION_RETENTION, instance);
        }
    }

    /** 지운 수. 지운 것이 있으면 그 일을 Audit Log 에 한 줄 남긴다. */
    Result purgeBefore(LocalDateTime cutoff) {
        SliceSweepCycle cycle = new SliceSweepCycle(slowSliceNanos);
        Counts counts = new Counts();
        Stop stop = purgeIdleSessions(cutoff, cycle, counts);
        if (stop == Stop.DONE) {
            stop = purgeSessionlessTurns(cutoff, cycle, counts);
        }
        if (stop == Stop.DONE) {
            // 조회 줄이 먼저다 — 선택은 조회 줄이 가리키는 동안 지워지지 않는다.
            purgeOldInquiries(cutoff, counts);
            purgeUnreferencedChoices(cutoff, counts);
        }
        int deletedTotal = counts.sessions + counts.turns + counts.inquiries + counts.choices;
        if (deletedTotal > 0 || stop != Stop.DONE) {
            log.info("대화 보관 기간 정리 - session {}건, turn {}건, 조회 {}건, 조회 목적 선택 {}건 삭제 (기준: {} 이전, {}일){}",
                    counts.sessions, counts.turns, counts.inquiries, counts.choices, cutoff, retentionDays,
                    stop.logSuffix());
        }
        if (deletedTotal > 0) {
            auditLogService.recordAs(AuditLogService.ACTOR_CONVERSATION_RETENTION,
                    AuditLogService.ACTION_CONVERSATION_PURGE, "before " + cutoff, true, null,
                    "sessions=" + counts.sessions + " turns=" + counts.turns + " inquiries=" + counts.inquiries
                            + " choices=" + counts.choices
                            + " retentionDays=" + retentionDays);
        }
        return new Result(counts.sessions, counts.turns, counts.inquiries, counts.choices, stop);
    }

    record Result(int sessions, int turns, int inquiries, int choices, Stop stop) {}

    private static final class Counts {
        int sessions;
        int turns;
        int inquiries;
        int choices;
        // 결과가 없는 turn 은 조각이 한 번에 비어 SliceSweepCycle 이 마감을 보지 않는다 — 주기가 lease 를 넘기지 않게 따로 본다.
        final long deadline = System.nanoTime() + SliceSweepCycle.WORK_BUDGET.toNanos();

        boolean outOfTime() {
            return System.nanoTime() - deadline > 0;
        }
    }

    private Stop purgeIdleSessions(LocalDateTime cutoff, SliceSweepCycle cycle, Counts counts) {
        // 말이 이어지는 대화는 건너뛰고 남는다 — 건너뛴 것은 다음 쪽에도 같은 자리라 그만큼 더 읽는다.
        Set<String> skipped = new HashSet<>();
        while (true) {
            List<String> page = sessionRepository.findIdleSessionIds(cutoff, PageRequest.of(0, PAGE + skipped.size()))
                    .stream().filter(id -> !skipped.contains(id)).collect(Collectors.toList());
            if (page.isEmpty()) {
                return Stop.DONE;
            }
            for (String sessionId : page) {
                if (counts.outOfTime()) {
                    return Stop.OUT_OF_TIME;
                }
                if (continuesInChat(sessionId, cutoff)) {
                    skipped.add(sessionId);
                    continue;
                }
                try {
                    Stop stop = eraseSession(sessionId, cycle, counts);
                    if (stop != Stop.DONE) {
                        return stop;
                    }
                    counts.sessions++;
                } catch (Exception e) {
                    skipped.add(sessionId);
                    log.warn("[conversation-retention] session 정리 실패(다음 주기 재시도) - sessionId={}: {}",
                            sessionId, e.getMessage());
                }
            }
        }
    }

    private boolean continuesInChat(String sessionId, LocalDateTime cutoff) {
        ChatMessageRepository messages = chatMessageRepository.getIfAvailable();
        return messages != null && messages.existsBySessionIdAndCreatedAtGreaterThanEqual(sessionId, cutoff);
    }

    private Stop eraseSession(String sessionId, SliceSweepCycle cycle, Counts counts) {
        Set<String> turns = withDescendants(workflowRepository.findIdsBySessionId(sessionId));
        Stop stop = eraseTurns(turns, cycle, counts);
        if (stop != Stop.DONE) {
            return stop;
        }
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ChatMessageRepository messages = chatMessageRepository.getIfAvailable();
            ChatTextStoreService chatText = chatTextStoreService.getIfAvailable();
            if (messages != null) {
                if (chatText != null) {
                    chatText.deleteByEntityIds(ChatTextStoreEntityType.MESSAGE, messages.findIdsBySessionId(sessionId)
                            .stream().map(String::valueOf).collect(Collectors.toList()));
                }
                messages.deleteAllBySessionId(sessionId);
            }
            textStoreService.deleteByEntity(TextStoreEntityType.SESSION, sessionId);
            sessionRepository.deleteBySessionId(sessionId);
        });
        return Stop.DONE;
    }

    private Stop purgeSessionlessTurns(LocalDateTime cutoff, SliceSweepCycle cycle, Counts counts) {
        while (true) {
            List<String> roots = workflowRepository.findSessionlessRootIdsStartedBefore(
                    cutoff, SESSIONLESS_TYPES, PageRequest.of(0, PAGE));
            if (roots.isEmpty()) {
                return Stop.DONE;
            }
            int before = counts.turns;
            Stop stop = eraseTurns(withDescendants(roots), cycle, counts);
            if (stop != Stop.DONE) {
                return stop;
            }
            // 한 건도 못 지운 쪽은 다음 쪽도 같은 목록이다 — 맴돌지 않고 다음 주기로 넘긴다.
            if (counts.turns == before || roots.size() < PAGE) {
                return Stop.DONE;
            }
        }
    }

    /** turn 들을 {@link #TURNS_PER_TX} 개씩 한 트랜잭션으로 지운다 — 결과는 그 앞에 조각마다 커밋하며 비운다. */
    private Stop eraseTurns(Set<String> turns, SliceSweepCycle cycle, Counts counts) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        for (List<String> batch : partition(turns, TURNS_PER_TX)) {
            for (String workflowId : batch) {
                Stop stop = cycle.empty(() -> eraser.emptyResultSlice(workflowId));
                if (stop != Stop.DONE) {
                    return stop;
                }
            }
            tx.executeWithoutResult(status -> batch.forEach(eraser::deleteWorkflow));
            counts.turns += batch.size();
            if (counts.outOfTime()) {
                return Stop.OUT_OF_TIME;
            }
        }
        return Stop.DONE;
    }

    /** {@code roots} 와 그 아래로 띄운 turn 전부 — 부모 연결을 따라 내려간다. */
    private Set<String> withDescendants(List<String> roots) {
        Set<String> all = new LinkedHashSet<>(roots);
        List<String> frontier = new ArrayList<>(roots);
        while (!frontier.isEmpty()) {
            List<String> next = new ArrayList<>();
            for (Object[] pair : InListChunks.query(frontier, workflowRepository::findChildIdsOf)) {
                String child = (String) pair[1];
                if (all.add(child)) {
                    next.add(child);
                }
            }
            frontier = next;
        }
        return all;
    }

    private static List<List<String>> partition(Set<String> ids, int size) {
        List<String> all = new ArrayList<>(ids);
        List<List<String>> parts = new ArrayList<>();
        for (int i = 0; i < all.size(); i += size) {
            parts.add(all.subList(i, Math.min(all.size(), i + size)));
        }
        return parts;
    }

    private void purgeOldInquiries(LocalDateTime cutoff, Counts counts) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        while (true) {
            Integer deleted = tx.execute(status -> {
                List<Long> ids = inquiryRepository.findIdsOccurredBefore(cutoff, PageRequest.of(0, CHOICE_SLICE));
                return ids.isEmpty() ? 0 : inquiryRepository.deleteByIdInAndOccurredBefore(ids, cutoff);
            });
            if (deleted == null || deleted == 0) {
                return;
            }
            counts.inquiries += deleted;
        }
    }

    private void purgeUnreferencedChoices(LocalDateTime cutoff, Counts counts) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        while (true) {
            Integer deleted = tx.execute(status -> {
                List<Long> ids = choiceRepository.findUnreferencedIdsChosenBefore(cutoff,
                        PageRequest.of(0, CHOICE_SLICE));
                return ids.isEmpty() ? 0 : choiceRepository.deleteByIdInAndChosenBefore(ids, cutoff);
            });
            if (deleted == null || deleted == 0) {
                return;
            }
            counts.choices += deleted;
        }
    }
}
