package com.daquv.quviagent.trigger;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.session.TriggerTurns;
import com.daquv.quviagent.store.FinishedTurns;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;

/**
 * 트리거 시험의 받침 — 실제 DB 위의 트리거·발화·턴 기록과 계정, 대화를 여는 문만 가짜다. 같은 DB 를 보는 인스턴스 여럿은 받침을
 * 여럿 짓는다.
 */
abstract class TriggerRig {

    static final String OWNER = "owner1";
    static final String OTHER = "user2";
    static final long UNIVERSE = 7L;

    @Autowired
    QuringTriggerRepository triggers;
    @Autowired
    QuringTriggerFireRepository fires;
    @Autowired
    QuringTriggerMoveRepository moves;
    @Autowired
    QuringTriggerTargetRepository targets;
    @Autowired
    LongTexts texts;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    Accounts accounts;
    @Autowired
    FinishedTurns finished;
    @Autowired
    SessionStore store;

    /** 대화를 여는 문의 가짜 — 연 턴을 적고, 거절을 걸 수 있다. */
    static final class Opened implements TriggerFiring.Turns {

        record Start(String owner, Long universeId, long triggerId, String title, String text, String orchestrator,
                     String model, String effort) {
        }

        /** 이미 있는 대화에 이은 턴. */
        record Next(String session, String owner, long triggerId, String named, String title, String text) {
        }

        final List<Start> starts = new CopyOnWriteArrayList<>();
        final List<Next> nexts = new CopyOnWriteArrayList<>();
        /** 대화의 형편 — 적지 않은 대화는 비어 있다. */
        final Map<String, TriggerTurns.Reach> reach = new ConcurrentHashMap<>();
        /** 끊긴 턴을 앱이 곧 이어 갈 대화. */
        final Set<String> continuing = ConcurrentHashMap.newKeySet();
        /** 지운 대화, 지운 차례대로. */
        final List<String> ended = new CopyOnWriteArrayList<>();
        /** 끝난 대화를 지금 어떻게 할 것인가 — null 이면 지운다. */
        volatile TriggerTurns.End end;
        volatile TriggerTurns.Refused refuse;
        volatile RuntimeException breaks;
        /** 새 대화를 여는 사이에 일어나는 일. */
        volatile Runnable meanwhile = () -> {
        };
        /** 새 대화를 열되 말을 넘기기 앞에, 그리고 넘긴 바로 뒤에 일어나는 일. */
        volatile Runnable opening = () -> {
        };
        volatile Runnable handedOver = () -> {
        };
        private final AtomicInteger seq = new AtomicInteger();

        @Override
        public TriggerTurns.Started start(String owner, String ownerName, Long universeId, long triggerId,
                                          String title, String text, String orchestrator, String model,
                                          String effort, Consumer<String> handingOver) {
            if (refuse != null) {
                throw refuse;
            }
            opening.run();
            if (breaks instanceof TriggerTurns.NotOpened) {
                throw breaks;
            }
            handOver(handingOver, "c-trigger-" + (seq.get() + 1));
            handedOver.run();
            if (breaks != null) {
                throw breaks;
            }
            starts.add(new Start(owner, universeId, triggerId, title, text, orchestrator, model, effort));
            meanwhile.run();
            int n = seq.incrementAndGet();
            return new TriggerTurns.Started("c-trigger-" + n, "workflow-trigger-" + n);
        }

        @Override
        public TriggerTurns.Reach reach(String sessionId, String owner) {
            return reach.getOrDefault(sessionId, TriggerTurns.Reach.IDLE);
        }

        @Override
        public boolean awaitsContinuation(String sessionId) {
            return continuing.contains(sessionId);
        }

        @Override
        public TriggerTurns.End end(String sessionId, String owner) {
            if (end != null) {
                return end;
            }
            ended.add(sessionId);
            reach.put(sessionId, TriggerTurns.Reach.GONE);
            return TriggerTurns.End.DELETED;
        }

        @Override
        public TriggerTurns.Started next(String sessionId, String owner, long triggerId, String named, String title,
                                         String text, Consumer<String> handingOver) {
            if (refuse != null) {
                throw refuse;
            }
            handOver(handingOver, sessionId);
            nexts.add(new Next(sessionId, owner, triggerId, named, title, text));
            return new TriggerTurns.Started(sessionId, "workflow-trigger-" + seq.incrementAndGet());
        }
    }

    private static void handOver(Consumer<String> handingOver, String session) {
        try {
            handingOver.accept(session);
        } catch (RuntimeException e) {
            throw new TriggerTurns.NotOpened(e);
        }
    }

    /** 주인의 대화에 남긴 시스템의 말. */
    record Told(String code, long triggerId, String session, String reason) {
    }

    final List<Told> told = new CopyOnWriteArrayList<>();
    // 인스턴스들이 함께 보는 lease 하나 — 받침 여럿이 같은 대상을 다툰다.
    private final TriggerFiring.Exclusive exclusive = TriggerConfig.inThisProcess();

    final Opened opened = new Opened();

    void clean() {
        jdbc.update("DELETE FROM quring_trigger_move");
        jdbc.update("DELETE FROM quring_trigger_target");
        jdbc.update("DELETE FROM quring_trigger_fire");
        jdbc.update("DELETE FROM quring_trigger");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('trigger', 'trigger-fire')");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        TestPermissions.account(jdbc, OWNER);
        GroupRows.reach(jdbc, OWNER, UNIVERSE);
        TestPermissions.account(jdbc, OTHER);
        GroupRows.reach(jdbc, OTHER, UNIVERSE);
    }

    TriggerRecords records() {
        return new TriggerRecords(triggers, fires, moves, targets, texts, transactions);
    }

    TriggerService service(Clock clock) {
        return new TriggerService(records(), TriggerConfig.sources(finished), clock);
    }

    TriggerFiring firing() {
        return firing(opened);
    }

    TriggerFiring firing(TriggerFiring.Turns turns) {
        return firing(turns, Clock.systemUTC());
    }

    TriggerFiring firing(TriggerFiring.Turns turns, Clock clock) {
        return firing(records(), turns, clock);
    }

    TriggerFiring firing(TriggerRecords records, TriggerFiring.Turns turns, Clock clock) {
        return new TriggerFiring(records, turns, accounts, finished, exclusive, (code, trigger, session, reason) ->
                told.add(new Told(code, trigger.getTriggerId(), session, reason)), clock);
    }

    TriggerSource source(TriggerSourceKind kind) {
        return TriggerConfig.sources(finished).get(kind);
    }

    static TriggerService.Draft draft(TriggerSourceKind source, TurnScope scope, String cron) {
        return new TriggerService.Draft("Read each turn", source, scope, cron, "Prospector", "Leave Suggestions.");
    }

    /** 끝난(또는 도는) 맨 위 턴 하나를 그 사람의 목록에 서는 대화에 적는다. */
    String turn(String person, long universe, String question, boolean finish, Long trigger) {
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", person);
        store.stampUniverse(session, universe);
        return turnIn(session, person, question, finish, trigger);
    }

    String turnIn(String session, String person, String question, boolean finish, Long trigger) {
        String workflow = "turn-" + id();
        if (trigger != null) {
            store.stampNextTurn(session, trigger);
        }
        WorkflowLog log = store.beginWorkflow(session, workflow, person, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.message(LlmMessage.user(question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-" + workflow, question,
                false)));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall("call-" + workflow, "RunQuery",
                Map.of("sql", "SELECT branch, SUM(amount) FROM sales GROUP BY branch"), "completed",
                "{\"rowCount\":3,\"rows\":[[\"Seoul\",120],[\"Busan\",80],[\"Daegu\",40]]}", null, null, null, null)
                .withSql("SELECT branch, SUM(amount) FROM sales GROUP BY branch")));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("a-" + workflow,
                "Seoul sold the most.")));
        if (finish) {
            log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        }
        return workflow;
    }

    static LocalDateTime utcNow() {
        return LocalDateTime.now(Clock.systemUTC());
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
