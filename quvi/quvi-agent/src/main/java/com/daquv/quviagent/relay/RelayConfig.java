package com.daquv.quviagent.relay;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.store.ConfirmationTexts;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.PeerForward;
import com.daquv.quviagent.coordination.Sweeper;
import com.daquv.quviagent.identity.InquiryPurposeHolds;
import com.daquv.quviagent.runtime.loop.LoopTuning;
import com.daquv.quviagent.words.PersonLanguage;

/**
 * 릴레이의 저장소는 {@code quvi.agent.relay.store} 로 고른다 — {@code db}(운영 기본)는 인스턴스가 한 DB 를 나누고(턴 토큰·감사 로그·
 * 확인 대기), {@code memory} 는 한 프로세스 안의 메모리 토큰 저장소·확인 대기소와 로그 감사다(시험·DB 없는 실행).
 */
@Configuration
class RelayConfig {

    @Bean
    Relay relay(WorkflowTokenStore tokenStore, AuditLog audit, ObjectProvider<ConfirmationBroker> broker,
                ObjectProvider<InquiryPurposeHolds> holds, ObjectProvider<TurnTokens> turnTokens,
                ObjectProvider<CardScreens> cardScreens, ObjectProvider<PcFileReads> pcFileReads,
                ObjectProvider<OpenableAddresses> openableAddresses, ObjectProvider<LoopTuning.Source> tuning) {
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), audit, tokenStore, broker.getIfAvailable());
        InquiryPurposeHolds held = holds.getIfAvailable();
        if (held != null) {
            relay.purposes(person -> held.take(person).map(h -> {
                Map<String, Object> purpose = new LinkedHashMap<>();
                purpose.put("code", h.code());
                if (h.reason() != null && !h.reason().isBlank()) {
                    purpose.put("reason", h.reason());
                }
                return purpose;
            }).orElse(null));
        }
        turnTokens.ifAvailable(relay::turnTokens);
        cardScreens.ifAvailable(relay::cardScreens);
        pcFileReads.ifAvailable(relay::pcFileReads);
        openableAddresses.ifAvailable(relay::openableAddresses);
        tuning.ifAvailable(source -> relay.callLimit(() -> source.current().toolTimeout()));
        return relay;
    }

    @Bean
    RelayFace relayFace(Relay relay, ObjectProvider<PersonLanguage> languages) {
        return new RelayFace(relay, person -> languages.getObject().of(person));
    }

    /**
     * 문을 가르는 필터({@link RelayDoorFilter}) 뒤, 본문을 읽는 것들 앞에 선다. 기다리는 시간은 오케스트레이터가 한 호출을 기다리는
     * 시간(턴 토큰의 수명과 같다)보다 길다 — 확인 카드를 기다리는 호출을 이 다리가 먼저 끊으면, 승인된 쓰기가 실패로 읽혀 되풀이된다.
     */
    @Bean
    FilterRegistrationBean<RelayForwardFilter> relayForwardFilter(Relay relay, InstanceRole role, AgentInstance self,
                                                                  Environment env) {
        PeerForward forward = new PeerForward(self, RelaySettings.DEFAULT.tokenLifetime().plusMinutes(1));
        FilterRegistrationBean<RelayForwardFilter> registration = new FilterRegistrationBean<>(
                new RelayForwardFilter(relay, role, forward, RelayListenerConfig.portOf(env)));
        registration.setEnabled(role.shared());
        registration.addUrlPatterns(RelayFace.PATH);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "quvi.agent.relay.store", havingValue = "db", matchIfMissing = true)
    static class Db {

        @Bean
        WorkflowTokenStore workflowTokenStore(QuringWorkflowTokenRepository repository,
                                              PlatformTransactionManager transactionManager, AgentInstance self) {
            return new DbWorkflowTokenStore(repository, transactionManager, self);
        }

        @Bean
        HeldTokens heldTokens(Relay relay, InstanceRole role) {
            return new HeldTokens(relay, role::shared);
        }

        @Bean
        ConfirmationBroker confirmationBroker(QuringConfirmationRepository repository, AuditLog audit,
                                              PlatformTransactionManager transactionManager, ConfirmationTexts texts) {
            return new DbConfirmationBroker(repository, transactionManager, Clock.systemUTC(), RelaySettings.DEFAULT,
                    audit, texts);
        }

        @Bean
        Sweeper relayHousekeeping(WorkflowTokenStore tokenStore, QuringConfirmationRepository repository,
                                  PlatformTransactionManager transactionManager, ConfirmationTexts texts) {
            return new RelayHousekeeping(tokenStore, repository, transactionManager, Clock.systemUTC(), texts);
        }

        @Bean
        AuditLogRetention auditLogRetention(QuringAuditLogRepository repository, AuditLog audit,
                                            PlatformTransactionManager transactionManager,
                                            @Value("${quvi.agent.audit-log.retention-days:0}") int retentionDays) {
            return new AuditLogRetention(repository, audit, transactionManager, Clock.systemUTC(), retentionDays);
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "quvi.agent.relay.store", havingValue = "memory")
    static class Memory {

        @Bean
        WorkflowTokenStore workflowTokenStore() {
            return new InMemoryWorkflowTokenStore();
        }
    }
}
