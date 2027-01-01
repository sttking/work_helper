package com.daquv.quviagent.mcpregistry;

import java.time.Clock;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.RegisteredServerTokens;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;
import com.daquv.quviagent.mcp.oauth.OAuthTokenClient;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.PersonalMcpServerSetting;

import lombok.extern.slf4j.Slf4j;

/** 대화·앱·시작 질문이 읽는 서버 목록과 그 서버를 부를 토큰 — 둘 다 등록부의 것이다. */
@Slf4j
@Configuration
class McpServersConfig {

    private record Listed(String name, String url) {
    }

    @Bean
    AttachedServers attachedServers(McpServers servers, Environment environment) {
        List<Listed> ignored = Binder.get(environment)
                .bind("quvi.agent.mcp-servers", Bindable.listOf(Listed.class)).orElse(List.of());
        if (ignored.stream().anyMatch(e -> e.url() != null && !e.url().isBlank())) {
            log.warn("[config] QUVI_AGENT_MCPSERVERS_<n>_* is no longer read — register the MCP Server in Settings"
                    + " (MCP Server tab)");
        }
        String allowed = environment.getProperty("quvi.agent.mcp-server.allowed-addresses");
        if (allowed != null && !allowed.isBlank()) {
            log.warn("[config] QUVI_AGENT_MCP_SERVER_ALLOWED_ADDRESSES is no longer read — any address but loopback,"
                    + " and link-local can be registered");
        }
        return new AttachedServers(servers::attachable);
    }

    @Bean
    PersonalMcpServers personalMcpServers(QuringPersonalMcpServerRepository repository, McpServers shared, McpOAuthService grants,
                                          ProtectedResources resources, PersonalRoutes routes,
                                          PersonalMcpServerSetting setting, Memberships memberships, AtRestCipher cipher,
                                          ObjectProvider<IssuerSettings> issuer, AuditLog audit,
                                          PlatformTransactionManager transactions) {
        PersonalMcpServers personal = new PersonalMcpServers(repository, shared, grants, resources, routes, setting,
                memberships, cipher, issuer, audit, transactions);
        grants.setPersonalRoutes(personal::routeFor);
        grants.setPersonalName(personal::nameAt);
        int moved = personal.resealAll();
        if (moved > 0) {
            log.info("[at-rest] {} personal MCP Server key(s) moved to the current key", moved);
        }
        return personal;
    }

    @Bean
    ServiceTokenCache serviceTokenCache(ObjectProvider<EgressHttpClient> egress) {
        EgressHttpClient http = egress.getIfAvailable();
        return http == null ? null : new ServiceTokenCache(new OAuthTokenClient(http), Clock.systemUTC());
    }

    @Bean
    PersonMcpTokens personMcpTokens(McpServers servers, McpOAuthService grants, RegisteredServerTokens minted,
                                    ObjectProvider<ServiceTokenCache> serviceTokens) {
        grants.setPreRegistered(servers::preRegisteredOAuth);
        grants.setRegisteredName(servers::nameAt);
        grants.setListedServers(servers::listedAt);
        return new RegistryMcpTokens(servers, grants, minted, serviceTokens.getIfAvailable());
    }
}
