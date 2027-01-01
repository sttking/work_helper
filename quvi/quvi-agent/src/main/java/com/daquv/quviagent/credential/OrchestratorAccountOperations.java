package com.daquv.quviagent.credential;

import java.time.Instant;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.contract.ClaudeAccountsApi;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.sandbox.SandboxSettings;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;

/**
 * 오케스트레이터 계정 풀(claude·codex)을 System Admin 이나 그 권한을 가진 사람이 다루는 일 — 설정 화면의 컨트롤러와 대화의 설정 도구가 같은 이 서비스를 부른다.
 * 문·감사가 여기 한 곳에 있다.
 *
 * <p>계약: 감사에는 어느 계정을 어떻게 고쳤는지만 남는다 — 토큰도 디렉토리도 대화도 싣지 않는다. 계정 토큰은 {@link #add} 말고는 지나지
 * 않는다. {@link SystemAdmins.Refused}, {@link OrchestratorAccounts.Rejected} 를 던질 수 있다.
 */
@Service
public class OrchestratorAccountOperations {

    static final String REFUSED = "only a System Admin or a holder of "
            + SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE + " manages the orchestrator accounts";

    private final SystemAdmins admins;
    private final OrchestratorAccounts accounts;
    private final CredentialSettings settings;
    private final SandboxSettings sandbox;
    private final AuditLog audit;

    OrchestratorAccountOperations(SystemAdmins admins, OrchestratorAccounts accounts, CredentialSettings settings,
                                  SandboxSettings sandbox, AuditLog audit) {
        this.admins = admins;
        this.accounts = accounts;
        this.settings = settings;
        this.sandbox = sandbox;
        this.audit = audit;
    }

    public boolean mayManage(String userId) {
        return admins.holds(userId, SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE);
    }

    public boolean canAddByName() {
        return accounts.canAddByName();
    }

    public static OrchestratorAccounts.Kind kind(String wire) {
        return OrchestratorAccounts.Kind.ofWire(wire)
                .orElseThrow(() -> new OrchestratorAccounts.Rejected("claudeAccount.unknown", "no such orchestrator"));
    }

    public ClaudeAccountsApi.Overview overview(String userId, OrchestratorAccounts.Kind kind) {
        admins.require(userId, SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE, REFUSED);
        return overview(kind);
    }

    public ClaudeAccountsApi.Overview add(String userId, OrchestratorAccounts.Kind kind, String name, String token) {
        admins.require(userId, SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE, REFUSED);
        accounts.add(kind, userId, name, token);
        record(userId, kind, name, "add");
        return overview(kind);
    }

    public ClaudeAccountsApi.Overview remove(String userId, OrchestratorAccounts.Kind kind, String name) {
        admins.require(userId, SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE, REFUSED);
        accounts.remove(kind, userId, name);
        record(userId, kind, name, "remove");
        return overview(kind);
    }

    public ClaudeAccountsApi.Overview pause(String userId, OrchestratorAccounts.Kind kind, String name) {
        admins.require(userId, SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE, REFUSED);
        accounts.pause(kind, userId, name);
        record(userId, kind, name, "pause");
        return overview(kind);
    }

    public ClaudeAccountsApi.Overview resume(String userId, OrchestratorAccounts.Kind kind, String name) {
        admins.require(userId, SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE, REFUSED);
        accounts.resume(kind, userId, name);
        record(userId, kind, name, "resume");
        return overview(kind);
    }

    public ClaudeAccountsApi.Reassigned reassign(String userId, OrchestratorAccounts.Kind kind, String name, String to) {
        admins.require(userId, SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE, REFUSED);
        OrchestratorAccounts.Moved moved = accounts.reassign(kind, userId, name, to);
        record(userId, kind, name, "reassign");
        return new ClaudeAccountsApi.Reassigned(moved.moved(), moved.running(), moved.withoutRecord());
    }

    private ClaudeAccountsApi.Overview overview(OrchestratorAccounts.Kind kind) {
        boolean active = settings.source() == CredentialSettings.Source.POOL;
        String why = active ? null : sandbox.tier() == SandboxTier.TIER_0 ? "SANDBOX_NONE" : "SOURCE";
        ClaudeAccountsApi.Pool pool = new ClaudeAccountsApi.Pool(active, settings.source().wire(),
                sandbox.tier().wire(), why, accounts.canAddByName());
        return new ClaudeAccountsApi.Overview(pool, accounts.list(kind).stream().map(OrchestratorAccountOperations::view)
                .toList());
    }

    private static ClaudeAccountsApi.Account view(OrchestratorAccounts.View v) {
        return new ClaudeAccountsApi.Account(v.name(), v.email(), v.signIn().name(), v.paused(),
                text(v.limitedUntil()), v.sessions(), v.dir().toString(), v.fiveHourUtil(), text(v.fiveHourReset()),
                v.sevenDayUtil(), text(v.sevenDayReset()), window(v.primary()), window(v.secondary()));
    }

    private static ClaudeAccountsApi.Window window(OrchestratorAccounts.Window w) {
        return w == null ? null : new ClaudeAccountsApi.Window(w.usedPercent(), text(w.resetsAt()), w.minutes(),
                text(w.readAt()));
    }

    private static String text(Instant at) {
        return at == null ? null : at.toString();
    }

    private void record(String userId, OrchestratorAccounts.Kind kind, String name, String what) {
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                kind.wire() + "-account:" + name, null, what, null, null));
    }
}
