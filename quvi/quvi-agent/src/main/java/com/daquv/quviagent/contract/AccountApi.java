package com.daquv.quviagent.contract;

import java.util.List;

/**
 * Request and response bodies of {@code /api/auth/account/**} — a signed-in person's own account, reached with the
 * sign-in session only. The person is the session's; no body names whose account it is.
 *
 * <p>Trap: a body that carries a password or code prints {@code [hidden]} in its {@code toString}.
 */
public final class AccountApi {

    private AccountApi() {
    }

    /**
     * {@code passwordSignIn} false means the identity provider owns the password and second factor, so the screen
     * offers neither. {@code adminActions} names the admin actions this person may take now: {@code signingKey.rotate},
     * {@code permissions.read}, {@code webSearch.configure}, {@code chatSurfaces.configure}, {@code conversationRetention.configure},
     * {@code llm.configure}, {@code claudeAccounts.manage}, {@code sandboxProfiles.configure}, {@code rooms.configure}, {@code branding.configure}, {@code noticeRooms.manage}, {@code screenText.configure} and {@code mcpServers.manage}; the API refuses the rest whatever the screen shows.
     * {@code universeIds} are the person's Universes (those linked to the Groups they are a member of), smallest id first;
     * {@code defaultUniverseId} is the one a conversation stands in when it names none, absent when they have none.
     */
    @WireRecord
    public record MyAccount(String loginId, String name, boolean passwordSignIn, AuthenticatorStatus authenticator,
                            List<String> adminActions, List<Long> universeIds, Long defaultUniverseId) {
    }

    /** Chooses the default Universe; it must be one of the person's Universes. */
    @WireRecord
    public record DefaultUniverseRequest(Long universeId) {
    }

    /**
     * The second factor (an authenticator app's code). Trap: named {@code authenticator} on the wire because
     * "secondFactor" holds "actor", which the contract's identity-property check refuses. {@code recoveryCodesLeft} is a
     * count; the codes are shown only when they are made.
     */
    @WireRecord
    public record AuthenticatorStatus(boolean enabled, boolean requiredByPolicy, long recoveryCodesLeft) {
    }

    @WireRecord
    public record NameRequest(String name) {
    }

    @WireRecord
    public record PasswordChangeRequest(String currentPassword, String password) {
        @Override
        public String toString() {
            return "PasswordChangeRequest[hidden]";
        }
    }

    /** {@code code} is the current TOTP code or an unused recovery code. */
    @WireRecord
    public record CurrentCodeRequest(String code) {
        @Override
        public String toString() {
            return "CurrentCodeRequest[hidden]";
        }
    }

    @WireRecord
    public record RecoveryCodes(List<String> recoveryCodes) {
        @Override
        public String toString() {
            return "RecoveryCodes[hidden]";
        }
    }

    /**
     * An outside client the person consented to. {@code clientName} is what the client called itself when it registered
     * — absent for a consent given before names were kept. Times are epoch ms; {@code lastUsedAt} is the last refresh.
     */
    @WireRecord
    public record ConnectedClient(String id, String clientName, Long connectedAt, Long lastUsedAt) {
    }

    @WireRecord
    public record ConnectedClientList(List<ConnectedClient> clients) {
    }

    /**
     * An address an outside MCP client may be given, as the issuer names it for a token's audience. quring only mints
     * tokens for it and cannot list its tools. {@code reachableFromInternet} is judged from the address alone: false means
     * it surely cannot be reached from the internet.
     */
    @WireRecord
    public record McpSurface(String url, boolean reachableFromInternet) {
    }

    /** The addresses the deployment added, in address order, then quring's own MCP Server while it is open. */
    @WireRecord
    public record McpConnection(List<McpSurface> surfaces) {
    }

    /** {@code keyId} is the new active key's {@code kid}. */
    @WireRecord
    public record SigningKeyRotated(String keyId) {
    }
}
