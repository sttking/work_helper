package com.daquv.quviagent.trigger;

import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.llmsetting.LlmModels;
import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.license.DeploymentLicense;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.session.TriggerTurns;
import com.daquv.quviagent.session.WaitSource;
import com.daquv.quviagent.store.FinishedTurns;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionMergeBlocks;
import com.daquv.quviagent.store.SessionStore;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Conversation Trigger — 대화 면이 선 배포면 늘 선다(트리거의 턴은 주인의 보통 대화의 턴이다). 따로 켜는 스위치는 없다: 트리거는 사람이
 * 대화에서 도구로 만들고, 만든 사람의 것만 발화한다.
 */
@Configuration
class TriggerConfig {

    // 대화를 열고 첫 턴을 세우는 데 드는 때 — 쥔 인스턴스가 죽으면 이만큼 뒤에 다른 쪽이 잇는다.
    private static final long TARGET_LEASE_SECONDS = 300;

    @Bean
    TriggerRecords triggerRecords(QuringTriggerRepository triggers, QuringTriggerFireRepository fires,
                                  QuringTriggerMoveRepository moves, QuringTriggerTargetRepository targets,
                                  LongTexts texts,
                                  PlatformTransactionManager transactions) {
        return new TriggerRecords(triggers, fires, moves, targets, texts, transactions);
    }

    @Bean
    TriggerService triggerService(TriggerRecords records, FinishedTurns finished, McpSource mcp, LlmModels models) {
        return new TriggerService(records, sources(finished, mcp), Clock.systemUTC(), new TriggerService.Models() {
            @Override
            public String named(String owner, Long universe, String orchestrator, String model) {
                return models.namedModel(owner, universe, orchestrator, model);
            }

            @Override
            public String label(String model) {
                return models.nameOf(model);
            }
        });
    }

    // 닫는 것은 스케줄러다 — 구독을 여는 것도 그 tick 이다.
    @Bean(destroyMethod = "")
    McpSource mcpTriggerSource(Relay relay, PersonRuns runs, PersonMcpTokens tokens, AttachedServers servers,
                               Memberships memberships) {
        SourceServers reads = servers(relay, runs, tokens, servers, memberships);
        return new McpSource(reads, new SourceSubscriptions(reads, Clock.systemUTC()));
    }

    /** 대화가 기다리는 것을 읽는 길 — 트리거의 저장한 호출과 같은 grant, 같은 게이트를 지난다. */
    @Bean
    WaitSource waitSource(Relay relay, PersonRuns runs, PersonMcpTokens tokens, AttachedServers servers,
                          Memberships memberships) {
        return new McpWaitSource(servers(relay, runs, tokens, servers, memberships));
    }

    private static SourceServers servers(Relay relay, PersonRuns runs, PersonMcpTokens tokens, AttachedServers servers,
                                         Memberships memberships) {
        return new SourceServers(relay, runs, tokens, servers, (person, universe) -> {
            Memberships.Restrictions r = memberships.restrictions(person, universe);
            return new ToolRules(r.toolsOff(), r.toolsAsk(), r.serversOff());
        });
    }

    static Map<TriggerSourceKind, TriggerSource> sources(FinishedTurns finished, TriggerSource... outside) {
        return Stream.concat(Stream.of(new TurnEndedSource(finished), new ScheduleSource(), new OnceSource(),
                new CallSource()), Stream.of(outside))
                .collect(Collectors.toUnmodifiableMap(TriggerSource::kind, Function.identity()));
    }

    /** 옮긴 보고서의 자동 갱신 — 앱이 쓰는 문은 이것뿐이고 {@link TriggerService} 는 이 패키지 밖에 열지 않는다. */
    @Bean
    AppRefreshTriggers appRefreshTriggers(TriggerService service) {
        return new AppRefreshTriggers(service, Clock.systemUTC());
    }

    @Bean
    TurnSight turnSight(FinishedTurns finished, SessionStore store, Accounts accounts) {
        return new TurnSight(finished, store, accounts);
    }

    /** 대화의 턴에 서는 도구 — 어댑터가 턴마다 그 턴의 사람으로 짓는다. 대화를 여는 문에 기대지 않는다(어댑터가 그 문보다 먼저 선다). */
    @Bean
    TriggerTools triggerTools(TriggerService service, TurnSight sight, SessionStore store,
                              SessionMergeBlocks mergeBlocks) {
        return new TriggerTools(service, sight, store, mergeBlocks::isOn, Clock.systemUTC());
    }

    @Bean
    TriggerFiring triggerFiring(TriggerRecords records, TriggerTurns turns, Accounts accounts,
                                FinishedTurns finished, ObjectProvider<LeaseService> leases) {
        LeaseService service = leases.getIfAvailable();
        return new TriggerFiring(records, new TriggerFiring.Turns() {
            @Override
            public TriggerTurns.Reach reach(String sessionId, String owner) {
                return turns.reach(sessionId, owner);
            }

            @Override
            public boolean awaitsContinuation(String sessionId) {
                return turns.awaitsContinuation(sessionId);
            }

            @Override
            public TriggerTurns.Started next(String sessionId, String owner, long triggerId, String named, String title,
                                             String text, Consumer<String> handingOver) {
                if (blocked(triggerId)) {
                    turns.block(sessionId);
                }
                return turns.next(sessionId, owner, triggerId, named, title, text, handingOver);
            }

            @Override
            public TriggerTurns.End end(String sessionId, String owner) {
                return turns.end(sessionId, owner);
            }

            @Override
            public TriggerTurns.Started start(String owner, String ownerName, Long universeId, long triggerId,
                                              String title, String text, String orchestrator, String model,
                                              String effort, Consumer<String> handingOver) {
                return turns.start(owner, ownerName, universeId, triggerId, title, text, orchestrator, model, effort,
                        blocked(triggerId), handingOver);
            }

            private boolean blocked(long triggerId) {
                try {
                    return records.find(triggerId).map(QuringTrigger::blocksMerge).orElse(false);
                } catch (RuntimeException e) {
                    throw new TriggerTurns.NotOpened(e);
                }
            }
        }, accounts, finished, service == null ? inThisProcess()
                : (key, work) -> service.runExclusive(key, TARGET_LEASE_SECONDS, work),
                (code, trigger, sessionId, reason) -> turns.tell(trigger.getOwnerId(),
                        accounts.usable(trigger.getOwnerId()).map(Account::name).orElse(null), trigger.getUniverseId(),
                        trigger.getTriggerId(), trigger.getName(), trigger.getOrchestrator(), sessionId, code, reason),
                Clock.systemUTC());
    }

    /** 인스턴스가 하나인 배포 — 밖의 호출의 스레드와 tick 이 같은 대상을 함께 다루지 않게만 한다. */
    static TriggerFiring.Exclusive inThisProcess() {
        Set<String> held = ConcurrentHashMap.newKeySet();
        return (key, work) -> {
            if (!held.add(key)) {
                return false;
            }
            try {
                work.run();
            } finally {
                held.remove(key);
            }
            return true;
        };
    }

    /** 기동 때 한 번 — 옛 Conversation Trigger 를 옮긴다. 이미 옮긴 것은 건너뛰므로 몇 번 기동해도 같다. */
    @Bean
    ApplicationRunner triggerMove(JdbcTemplate jdbc, TriggerRecords records, ObjectMapper json) {
        TriggerMove move = new TriggerMove(jdbc, records, json, Clock.systemUTC());
        return args -> {
            try {
                move.run();
            } catch (RuntimeException e) {
                // 기동을 막지 않는다 — 다음 기동이 다시 본다.
                LoggerFactory.getLogger(TriggerMove.class).warn("[trigger-move] 이관이 멈췄다", e);
            }
        };
    }

    @Bean
    TriggerCalls triggerCalls(TriggerRecords records, TriggerFiring firing, ObjectMapper json) {
        return new TriggerCalls(records, firing, json, Clock.systemUTC());
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    TriggerScheduler triggerScheduler(TriggerRecords records, FinishedTurns finished, McpSource mcp,
                                      TriggerFiring firing,
                                      ObjectProvider<LeaseService> leases,
                                      DeploymentLicense license,
                                      InstanceRole role,
                                      @Value("${quvi.agent.trigger.tick-interval-ms:60000}") long tickIntervalMs,
                                      @Value("${quvi.agent.trigger.initial-delay-ms:60000}") long initialDelayMs,
                                      @Value("${quvi.agent.trigger.lease-seconds:300}") long leaseSeconds,
                                      @Value("${quvi.agent.trigger.max-fires-per-tick:20}") int maxFiresPerTick) {
        LeaseService service = leases.getIfAvailable();
        // 인스턴스 협조가 꺼진 배포는 인스턴스가 하나다 — 발화 표의 유일 키가 남은 겹침을 막는다.
        TriggerScheduler.Lease lease = service == null ? TriggerScheduler.Lease.ALWAYS : new TriggerScheduler.Lease() {
            @Override
            public boolean tryAcquire() {
                return service.tryAcquire(TriggerScheduler.LEASE_KEY, leaseSeconds);
            }

            @Override
            public boolean tryRenew() {
                return service.tryRenew(TriggerScheduler.LEASE_KEY, leaseSeconds);
            }

            @Override
            public void release() {
                service.release(TriggerScheduler.LEASE_KEY);
            }
        };
        TriggerScheduler scheduler = new TriggerScheduler(records, sources(finished, mcp), firing, lease, Clock.systemUTC(),
                maxFiresPerTick, initialDelayMs, tickIntervalMs);
        scheduler.onlyWhile(() -> license.serving() && role.opensTurns());
        return scheduler;
    }
}
