package com.daquv.quviagent.store;

import java.time.Clock;
import java.time.Duration;

import jakarta.persistence.EntityManager;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.Sweeper;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.QuietHours;
import com.daquv.quviagent.usage.ModelUsageHistory;

@Configuration
class AgentStoreConfig {

    @Bean
    DbSessionStore sessionStore(QuringSessionRepository sessions, QuringWorkflowRepository workflows,
                                QuringNodeRepository nodes, QuringSessionMemberRepository members,
                                QuringEventRepository events, QuringGenerationRepository generations,
                                QuringTextStoreRepository texts, PlatformTransactionManager transactionManager,
                                AgentInstance instance, QuringSessionReportRepository reports,
                                ModelUsageHistory modelUsage, Accounts accounts,
                                ObjectProvider<SessionDepartures> departures,
                                @Value("${quvi.agent.coordination.stale-ms:90000}") long staleMs) {
        DbSessionStore store = new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), instance, Math.max(1, staleMs / 1000));
        store.reports(reports);
        store.modelUsage(modelUsage);
        store.accounts(accounts::known);
        store.departures((sessionId, person, actor) -> departures.forEach(d -> d.left(sessionId, person, actor)));
        return store;
    }

    @Bean
    SubSessionStore subSessionStore(QuringSessionRepository sessions, QuringWorkflowRepository workflows,
                                    QuringDefaultChatRepository defaultChats, QuringSessionReportRepository reports,
                                    QuringEventRepository events, QuringTextStoreRepository texts,
                                    PlatformTransactionManager transactionManager) {
        return new SubSessionStore(sessions, workflows, defaultChats, reports, events, texts, transactionManager,
                Clock.systemUTC());
    }

    @Bean
    SessionWaitStore sessionWaitStore(QuringSessionWaitRepository waits, PlatformTransactionManager transactionManager) {
        return new SessionWaitStore(waits, transactionManager, Clock.systemUTC());
    }

    @Bean
    PersonCallStore personCallStore(QuringPersonCallRepository calls, PlatformTransactionManager transactionManager,
                                    QuietHours quietHours) {
        return new PersonCallStore(calls, transactionManager, Clock.systemUTC(), quietHours::of);
    }

    @Bean
    SessionOwners sessionOwners(QuringSessionRepository sessions, QuringWorkflowRepository workflows) {
        return new DbSessionOwners(sessions, workflows);
    }

    /** 다른 인스턴스가 쓴 새 사건을 붙은 스트림에 흘리는 주기 읽기 — 0 이하면 끈다(인스턴스가 하나인 배포). */
    @Bean(initMethod = "start", destroyMethod = "stop")
    SessionTail sessionTail(DbSessionStore store,
                            @Value("${quvi.agent.session.stream-poll-ms:1000}") long pollMs) {
        return new SessionTail(store, pollMs);
    }

    /** 다른 인스턴스에서 바뀐 대화 목록 줄을 열린 목록 스트림에 흘리는 주기 읽기 — 대화 스트림의 따라잡기와 같은 간격이다. */
    @Bean(initMethod = "start", destroyMethod = "stop")
    SessionListTail sessionListTail(DbSessionStore store,
                                    @Value("${quvi.agent.session.stream-poll-ms:1000}") long pollMs) {
        return new SessionListTail(store.listFeed(), pollMs);
    }

    @Bean
    WorkflowRecords workflowRecords(EntityManager em, QuringTextStoreRepository texts) {
        return new WorkflowRecords(em, texts);
    }

    @Bean
    FinishedTurns finishedTurns(QuringSessionRepository sessions, QuringWorkflowRepository workflows) {
        return new FinishedTurns(sessions, workflows);
    }

    @Bean
    Sweeper workflowSweeper(DbSessionStore store) {
        return new WorkflowSweeper(store);
    }

    @Bean
    Sweeper conversationRetention(EntityManager em, AuditLog audit, PlatformTransactionManager transactionManager,
                                  ConversationRetention.Days days,
                                  @Value("${quvi.agent.conversation-retention.interval-ms:3600000}") long intervalMs,
                                  @Value("${quvi.agent.conversation-retention.initial-delay-ms:600000}") long delayMs) {
        return new ConversationRetention(em, audit, transactionManager, Clock.systemUTC(), days,
                Duration.ofMillis(intervalMs), Duration.ofMillis(delayMs));
    }

    @Bean
    Sweeper roomRetention(EntityManager em, RoomStore rooms, AuditLog audit,
                          PlatformTransactionManager transactionManager, RoomRetention.Days days,
                          RoomRetention.FileBytes bytes,
                          @Value("${quvi.agent.conversation-retention.interval-ms:3600000}") long intervalMs,
                          @Value("${quvi.agent.conversation-retention.initial-delay-ms:600000}") long delayMs) {
        return new RoomRetention(em, rooms, audit, transactionManager, Clock.systemUTC(), days,
                bytes, Duration.ofMillis(intervalMs), Duration.ofMillis(delayMs));
    }
}
