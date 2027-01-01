package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.BaseIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 사람 하나를 지우면 그 사람의 MCP OAuth 권한만 거둔다. 권한 키 접두를 LIKE 로 지워, 사람 id 의 '_' 가 아무
 * 글자에나 맞아 kim_a 를 지우면 kim1a 의 MCP client 도 예고 없이 끊겼다(2026-11-07 리뷰). 사람 id 에 ':' 가 들어갈 수 있어
 * kim 을 지우면 kim:x 의 권한도 같은 접두로 지워졌다(2026-11-19 리뷰, #5355).
 */
class McpOAuthGrantRevokeIsExactTest extends BaseIntegrationTest {

    @Autowired private McpOAuthGrantStore grants;

    @Test
    void revokingAUserWithAnUnderscoreLeavesLookalikeUsersGrants() {
        grants.create("kim_a", "client-1", "Claude", "https://quvi.example/mcp", "{}", 1L);
        McpOAuthGrantStore.Grant other = grants.create("kim1a", "client-1", "Claude", "https://quvi.example/mcp", "{}", 1L);

        assertThat(grants.listFor("kim_a")).extracting(McpOAuthGrantStore.Grant::userId).containsExactly("kim_a");

        grants.revokeAllFor("kim_a");

        assertThat(grants.listFor("kim_a")).isEmpty();
        assertThat(grants.listFor("kim1a")).extracting(McpOAuthGrantStore.Grant::grantId).containsExactly(other.grantId());
    }

    @Test
    void revokingAUserLeavesGrantsOfAUserWhoseIdExtendsItWithAColon() {
        grants.create("kim", "client-1", "Claude", "https://quvi.example/mcp", "{}", 1L);
        McpOAuthGrantStore.Grant other = grants.create("kim:x", "client-1", "Claude", "https://quvi.example/mcp", "{}", 1L);
        assertThat(grants.findCached("kim:x", other.grantId())).isPresent();

        assertThat(grants.listFor("kim")).extracting(McpOAuthGrantStore.Grant::userId).containsExactly("kim");

        grants.revokeAllFor("kim");

        assertThat(grants.listFor("kim")).isEmpty();
        assertThat(grants.listFor("kim:x")).extracting(McpOAuthGrantStore.Grant::grantId).containsExactly(other.grantId());
        assertThat(grants.findCached("kim:x", other.grantId())).isPresent();
    }
}
