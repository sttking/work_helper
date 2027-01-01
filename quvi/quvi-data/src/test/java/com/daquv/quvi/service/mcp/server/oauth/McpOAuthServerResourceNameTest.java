package com.daquv.quvi.service.mcp.server.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.Base64;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.repository.OAuthCodeUseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.mcp.server.McpSurface;

/**
 * Purpose: incident — 2026-12-19, an MCP client that proposes a name from {@code resource_name} (quring's registration reading does, when the
 * server does not name itself) got {@code quvi-quvi-data}, because the name was "QUVI " + the surface's server name. The name
 * a connectable surface gives is one that, in lowercase letters and digits, is the surface's own server name.
 */
class McpOAuthServerResourceNameTest {

    private static String slug(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    }

    private static McpOAuthServer server() {
        McpOAuthSigningKey signingKey = new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]),
                mock(DeploymentSecrets.class));
        McpOAuthGrantStore grants = new McpOAuthGrantStore(mock(TextStoreService.class), InMemoryGrantRows.create(),
                mock(OAuthCodeUseRepository.class));
        return new McpOAuthServer(new McpOAuthTokens(signingKey), grants, mock(UserRepository.class),
                new McpOAuthFrontResource("", "", "", ""),
                new McpClientMetadataDocuments(url -> "{}", Clock.systemUTC(), ""),
                new PublicBaseUrl("https://quvi.example.com"));
    }

    @Test
    void theConnectableSurfacesNameThemselvesSoThatTheirNameIsTheServerName() {
        McpOAuthServer server = server();

        for (McpSurface surface : new McpSurface[] {McpSurface.DATA, McpSurface.ONE}) {
            Object name = server.protectedResourceMetadata(surface).get("resource_name");
            assertThat(slug(String.valueOf(name))).as(surface.name()).isEqualTo(surface.getServerName());
        }
        assertThat(server.protectedResourceMetadata(McpSurface.DATA)).containsEntry("resource_name", "QUVI Data");
        assertThat(server.protectedResourceMetadata(null)).containsEntry("resource_name", "QUVI");
    }
}
