package com.daquv.quviagent.apps;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.relay.Relay;

/**
 * 앱이 부를 수 있는 MCP 서버 — quring 에 등록된 MCP Server 가운데 부르는 사람 자신의 것으로 부르는 서버다. 앱은 서버를 그 서버가
 * 스스로 밝힌 이름으로, 없으면 등록한 이름으로 부른다. 쓴 확인 표는 릴레이와 같은 저장소({@code quvi.agent.relay.store})에 적는다.
 */
@Configuration
class AppToolConfig {

    @Bean
    AppToolCalls appToolCalls(Relay relay, PersonRuns runs, PersonMcpTokens mcpTokens, SignedPayloads signer,
                              AppConfirmationUses uses, AttachedServers attached, DeploymentReads own,
                              Memberships memberships) {
        return new AppToolCalls(relay, runs, mcpTokens, signer, attached,
                memberships::serversOffInApps, uses, own);
    }

    @Bean
    @ConditionalOnProperty(name = "quvi.agent.relay.store", havingValue = "db", matchIfMissing = true)
    AppConfirmationUses appConfirmationUses(QuringAppConfirmationUseRepository repository,
                                            PlatformTransactionManager transactionManager) {
        return new DbAppConfirmationUses(repository, transactionManager, Clock.systemUTC());
    }

    @Bean
    @ConditionalOnProperty(name = "quvi.agent.relay.store", havingValue = "memory")
    AppConfirmationUses inMemoryAppConfirmationUses() {
        return new InMemoryAppConfirmationUses(Clock.systemUTC());
    }
}
