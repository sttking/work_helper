package com.daquv.quviagent.contract;

import java.util.List;

/** Bodies of {@code /api/admin/claude-accounts}. */
public final class ClaudeAccountsApi {

    private ClaudeAccountsApi() {
    }

    /**
     * The account pool as it stands. {@code pool.active} is false when the orchestrators do not draw on the pool;
     * {@code pool.why} then names the reason — {@code SANDBOX_NONE} (no container, so no pool can stand) or {@code SOURCE}
     * (the deployment chose another credential source). {@code pool.rootSet} says whether an account can be added by name.
     */
    @WireRecord
    public record Overview(Pool pool, List<Account> accounts) {
    }

    @WireRecord
    public record Pool(Boolean active, String source, String sandboxTier, String why, Boolean rootSet) {
    }

    /**
     * One account. {@code signIn} is TOKEN (a long-lived token is kept), LOGIN (the account's directory holds a login) or
     * SIGNED_OUT. {@code limitedUntil} is an ISO-8601 instant, present while the account is held out for a limit.
     * {@code fiveHourUtil}/{@code fiveHourReset} and {@code sevenDayUtil}/{@code sevenDayReset} (percent, ISO-8601) are a Claude
     * account's windows as last read, absent when not read lately or when the subscription has no such window.
     * {@code primary} and {@code secondary} are a Codex account's windows as it last reported them, absent once over. {@code sessions} is the number of conversations pinned to it. The token itself is never in a response.
     */
    @WireRecord
    public record Account(String name, String email, String signIn, Boolean paused, String limitedUntil, Long sessions,
                          String configDir, Integer fiveHourUtil, String fiveHourReset, Integer sevenDayUtil,
                          String sevenDayReset, Window primary, Window secondary) {
    }

    /** One Codex window. {@code minutes} is its length; it and {@code resetsAt} are absent when not reported. */
    @WireRecord
    public record Window(Integer usedPercent, String resetsAt, Integer minutes, String readAt) {
    }

    /** {@code token} is optional — an account with none signs in through its directory. It is sealed at rest. */
    @WireRecord
    public record AddRequest(String name, String token) {
    }

    @WireRecord
    public record ReassignRequest(String to) {
    }

    /**
     * What a reassignment did: {@code moved} conversations now ride the target; {@code running} were skipped because a turn
     * is running; {@code withoutRecord} of the moved had no record to carry over and start a new Claude session.
     */
    @WireRecord
    public record Reassigned(Integer moved, Integer running, Integer withoutRecord) {
    }
}
