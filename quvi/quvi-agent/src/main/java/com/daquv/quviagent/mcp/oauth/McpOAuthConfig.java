package com.daquv.quviagent.mcp.oauth;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.llm.egress.RoutedEgressHttpClient;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.settings.Branding;

import lombok.extern.slf4j.Slf4j;

/**
 * MCP 서버의 OAuth client — 이 quring 의 공개 주소({@code quvi.agent.issuer.url})가 있어야 선다: 인가 서버가 사람을 돌려보낼 곳과
 * 이 quring 의 client 문서가 그 주소 아래에 있다.
 */
@Slf4j
@Configuration
@ConditionalOnExpression("!'${quvi.agent.issuer.url:}'.isBlank()")
class McpOAuthConfig {

    private static final long CONNECT_TIMEOUT_MS = 5_000L;

    @Bean
    McpOAuthService mcpOAuthService(QuringMcpClientGrantRepository grants, QuringMcpClientAuthRepository auths,
                                    AtRestCipher cipher, SignedPayloads signed, DeploymentSecrets secrets,
                                    Accounts accounts, AccountAudit audit, PlatformTransactionManager txm,
                                    ObjectProvider<LeaseService> leases,
                                    ObjectProvider<PcRoute.Source> pcRoutes, Branding branding,
                                    @Value("${quvi.agent.issuer.url}") String publicBase) {
        EgressHttpClient egress = new RoutedEgressHttpClient(CONNECT_TIMEOUT_MS, PcRoute::current);
        McpOAuthService service = new McpOAuthService(grants, auths, new OAuthDiscovery(egress),
                new OAuthTokenClient(egress), cipher, signed, secrets, accounts, audit, txm,
                new RefreshTurns(leaseOf(leases.getIfAvailable()), OAuthTokenClient.TIMEOUT_MS), publicBase.strip(),
                Clock.systemUTC(), branding::name);
        service.pcRoutes(pcRoutes.getIfAvailable());
        int moved = service.resealAll();
        if (moved > 0) {
            log.info("[at-rest] {} MCP grant(s) moved to the current key", moved);
        }
        return service;
    }

    // 인스턴스 협조가 꺼진 배포는 프로세스가 하나다.
    private static RefreshTurns.Lease leaseOf(LeaseService leases) {
        if (leases == null) {
            return RefreshTurns.Lease.ALWAYS;
        }
        return new RefreshTurns.Lease() {
            @Override
            public boolean tryAcquire(String key, long seconds) {
                return leases.tryAcquire(key, seconds);
            }

            @Override
            public void release(String key) {
                leases.release(key);
            }
        };
    }
}
