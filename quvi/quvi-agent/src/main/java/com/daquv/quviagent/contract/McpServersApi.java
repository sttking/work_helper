package com.daquv.quviagent.contract;

import java.util.List;

/**
 * Bodies of {@code /api/admin/mcp-servers} and {@code /api/mcp-servers/my-credentials}, the MCP Servers registered on
 * quring. Secret values are sealed at rest and never returned in responses.
 */
public final class McpServersApi {

    private McpServersApi() {
    }

    /**
     * {@code registeredAt} is an ISO-8601 instant. {@code authMode} is one of {@code OAUTH}, {@code SHARED_HEADER},
     * {@code PERSONAL_KEY}, {@code SERVICE_TOKEN}, {@code NONE}. Secret values are never exposed; {@code hasSecret}
     * reports whether a secret is stored. {@code reachedViaPc}: quring cannot reach the server itself — conversations reach it
     * through the PC of the person who made them, and nothing outside a conversation calls it. {@code toolScreens} is how many of its tools have a Tool Screen attached:
     * removing the server removes them.
     */
    @WireRecord
    public record McpServer(String name, String address, boolean asksBeforeWrites, boolean quringIssued,
                            String registeredBy, String registeredAt,
                            String authMode, String authHeaderName, String authHeaderPrefix,
                            String oauthClientId, String oauthTokenUrl, String oauthScope, boolean hasSecret,
                            boolean reachedViaPc, int toolScreens) {

        public McpServer(String name, String address, boolean asksBeforeWrites, boolean quringIssued,
                         String registeredBy, String registeredAt) {
            this(name, address, asksBeforeWrites, quringIssued, registeredBy, registeredAt,
                    "OAUTH", null, null, null, null, null, false, false, 0);
        }
    }

    /** By name. */
    @WireRecord
    public record McpServerList(List<McpServer> items) {
    }

    @WireRecord
    public record McpServerInput(String name, String address, Boolean asksBeforeWrites,
                                 String authMode, String authHeaderName, String authHeaderPrefix,
                                 String authSecret, String oauthClientId, String oauthTokenUrl, String oauthScope) {

        public McpServerInput(String name, String address, Boolean asksBeforeWrites) {
            this(name, address, asksBeforeWrites, null, null, null, null, null, null, null);
        }
    }

    /** A change to a registration — a field left out is not changed. */
    @WireRecord
    public record McpServerEdit(Boolean asksBeforeWrites,
                                String authHeaderName, String authHeaderPrefix, String authSecret,
                                String oauthClientId, String oauthTokenUrl, String oauthScope) {

        public McpServerEdit(Boolean asksBeforeWrites) {
            this(asksBeforeWrites, null, null, null, null, null, null);
        }
    }

    @WireRecord
    public record McpServerProbeInput(String address, String authMode) {

        public McpServerProbeInput(String address) {
            this(address, null);
        }
    }

    @WireRecord
    public record ProbeStep(String id, String state, String code, String detail) {
    }

    /** {@code reachedViaPc}: quring could not reach it, and the PC of the asking conversation did. */
    @WireRecord
    public record McpServerProbe(String address, boolean registrable, List<ProbeStep> steps, String suggestedName,
                                 String serverName, boolean quringIssued, List<String> scopes, boolean reachedViaPc) {

        public McpServerProbe(String address, boolean registrable, List<ProbeStep> steps, String suggestedName,
                              String serverName, boolean quringIssued, List<String> scopes) {
            this(address, registrable, steps, suggestedName, serverName, quringIssued, scopes, false);
        }
    }

    /** Personal API key registration for a {@code PERSONAL_KEY} MCP Server. */
    @WireRecord
    public record PersonalCredentialInput(String secret) {
    }

    @WireRecord
    public record PersonalCredentialSummary(String serverName, String updatedAt) {
    }

    @WireRecord
    public record PersonalCredentialList(List<PersonalCredentialSummary> items) {
    }

    /**
     * The signed-in person's own connection to an MCP Server they sign in to. {@code ref} equals the {@code c} in the body
     * of a consent link's ticket made for the same person and server; it opens nothing. {@code connectedAt}: ISO-8601 UTC,
     * when they last consented; absent when not connected.
     */
    @WireRecord
    public record PersonalConnection(String serverName, String ref, boolean connected, String connectedAt) {
    }

    @WireRecord
    public record PersonalConnectionList(List<PersonalConnection> items) {
    }
}
