package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ConnectException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpClientException;

/**
 * invariant — when the first of several listed servers cannot be reached, a person's consent still finds the authorization
 * server at the next one, which must name the first as its resource; what an https server says is never read over http.
 *
 * Rule: ET-I6
 */
class OAuthDiscoveryListedServersTest {

    private static final String FIRST = "https://down.example/mcp";

    private final List<String> read = new ArrayList<>();
    private String resource = FIRST;

    private OAuthDiscovery discovery(String next) {
        OAuthDiscovery discovery = new OAuthDiscovery(url -> {
            read.add(url);
            if (url.startsWith("https://down.example/")) {
                throw new ConnectException("refused");
            }
            return url.contains("oauth-protected-resource")
                    ? "{\"resource\":\"" + resource + "\",\"authorization_servers\":[\"https://as.example\"]}"
                    : "{\"authorization_endpoint\":\"https://as.example/authorize\",\"token_endpoint\":"
                            + "\"https://as.example/token\",\"code_challenge_methods_supported\":[\"S256\"]}";
        });
        discovery.listedServers(server -> List.of(URI.create(server), URI.create(next)));
        return discovery;
    }

    @Test
    void theNextListedServerSaysTheAuthorizationServerOfTheFirst() {
        assertThat(discovery("https://up.example/mcp").resolve(FIRST).issuer()).isEqualTo("https://as.example");
        assertThat(read).contains("https://up.example/.well-known/oauth-protected-resource/mcp");
    }

    @Test
    void aServerThatNamesAnotherResourceOrIsReadOverHttpIsNotBelieved() {
        resource = "https://up.example/mcp";
        assertThatThrownBy(() -> discovery("https://up.example/mcp").resolve(FIRST)).isInstanceOf(McpClientException.class);

        resource = FIRST;
        read.clear();
        assertThatThrownBy(() -> discovery("http://up.example/mcp").resolve(FIRST)).isInstanceOf(McpClientException.class);
        assertThat(read).noneMatch(url -> url.startsWith("http://"));
    }
}
