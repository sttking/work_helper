package com.daquv.quviagent.coordination;

import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 인스턴스 협조 — 등록·Lease·신호·주기 정리. {@code quvi.agent.coordination.enabled=false} 는 DB 를 나누지 않는 시험 실행용이다:
 * 켜 두지 않으면 인스턴스 행이 없어 도는 턴의 소유자가 모두 죽은 것으로 보인다.
 */
@Configuration
class CoordinationConfig {

    /** 이 프로세스의 쌍 — 협조 기능을 끄더라도 턴의 소유자 칸을 채우는 데 쓴다. */
    @Bean
    AgentInstance agentInstance(@Value("${quvi.agent.instance-id:${QUVI_INSTANCE_ID:}}") String configured) {
        return AgentInstance.boot(configured);
    }

    @Bean
    InstanceRole instanceRole(QuringActiveInstanceRepository active, QuringInstanceRepository instances,
                              AgentInstance self, PlatformTransactionManager transactionManager,
                              @Value("${quvi.agent.instance-address:}") String address,
                              @Value("${quvi.agent.coordination.enabled:true}") boolean coordinated,
                              @Value("${quvi.agent.coordination.stale-ms:90000}") long staleMs) {
        return new InstanceRole(active, instances, self, transactionManager, coordinated ? address : null, staleMs);
    }

    @Bean
    PeerForward peerForward(AgentInstance self,
                            @Value("${quvi.agent.instance-forward-timeout-ms:300000}") long timeoutMs) {
        return new PeerForward(self, Duration.ofMillis(timeoutMs));
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "quvi.agent.coordination.enabled", havingValue = "true", matchIfMissing = true)
    static class Enabled {

        @Bean
        InstanceRegistry instanceRegistry(QuringInstanceRepository repository, AgentInstance self,
                                          PlatformTransactionManager transactionManager,
                                          @Value("${quvi.agent.coordination.stale-ms:90000}") long staleMs,
                                          // 시험만 끈다 — 표시를 바꾸는 시험이 같은 DB 를 쓰는 다른 context 로 JVM 을 끝내지 않게.
                                          @Value("${quvi.agent.coordination.end-when-refused:true}") boolean endWhenRefused,
                                          InstanceRole role, InstanceEntry entry) {
            role.claimIfNever();
            return new InstanceRegistry(repository, self, transactionManager, staleMs, role.address(), entry,
                    endWhenRefused ? () -> Runtime.getRuntime().halt(1) : () -> { });
        }

        @Bean
        LeaseService leaseService(QuringLeaseRepository repository, AgentInstance self,
                                  PlatformTransactionManager transactionManager) {
            return new LeaseService(repository, self, transactionManager);
        }

        @Bean
        InstanceMessages instanceMessages(QuringInstanceMessageRepository repository, AgentInstance self,
                                          PlatformTransactionManager transactionManager, InstanceRegistry registry) {
            return new InstanceMessages(repository, self, transactionManager, registry.staleSeconds());
        }

        @Bean
        AgentSweep agentSweep(LeaseService leases, InstanceRegistry registry, List<Sweeper> sweepers,
                              @Value("${quvi.agent.coordination.sweep-lease-ms:120000}") long leaseMs,
                              InstanceRole role) {
            return new AgentSweep(leases, registry, sweepers, Math.max(1, leaseMs / 1000), role::opensTurns);
        }
    }
}
