package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.contract.LlmSettingsApi;
import com.daquv.quviagent.issuer.SigningKeyOperations;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.llmsetting.LlmSettingsOperations;
import com.daquv.quviagent.permission.TestPermissions;

/**
 * invariant — a System Admin setting is opened to a person who holds its Permission through a Custom Role, at the
 * screen's door and the conversation's alike, and that Permission opens no other setting. The settings that decide who
 * a person is or what a conversation may reach — the sign-in provider connection, the signing key and the sandbox
 * profiles — open to a System Admin only, whatever the person holds. A refused try is recorded under the Permission
 * that would have opened it.
 *
 * Rule: PID-I40
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
class DelegatedSettingsTest {

    private static final Map<String, String> DELEGATED = Map.ofEntries(
            Map.entry("llm-providers", SettingPermissions.LLM_CONFIGURE),
            Map.entry("llm-models", SettingPermissions.LLM_CONFIGURE),
            Map.entry("llm-defaults", SettingPermissions.LLM_CONFIGURE),
            Map.entry("llm-call-policy", SettingPermissions.LLM_CONFIGURE),
            Map.entry("llm-loop-tuning", SettingPermissions.LLM_CONFIGURE),
            Map.entry("web-search", SettingPermissions.WEB_SEARCH_CONFIGURE),
            Map.entry("chat-surfaces", SettingPermissions.CHAT_SURFACE_CONFIGURE),
            Map.entry("conversation-retention", SettingPermissions.CONVERSATION_RETENTION_CONFIGURE),
            Map.entry("rooms", SettingPermissions.ROOM_SETTINGS_CONFIGURE),
            Map.entry("orchestrator-accounts", SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE),
            Map.entry("orchestrator-adapters", SettingPermissions.ORCHESTRATOR_ADAPTER_CONFIGURE),
            Map.entry("pc-files", SettingPermissions.PC_FILES_CONFIGURE));
    private static final Set<String> SYSTEM_ADMIN_ONLY = Set.of("idp-connection", "signing-key", "sandbox-profiles", "branding",
            "stored-times", "attachment-limits", "workspace-retention");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private List<SettingArea> areas;
    @Autowired
    private SettingPermissions settingPermissions;
    @Autowired
    private LlmSettingsOperations llm;
    @Autowired
    private LlmRegistry registry;
    @Autowired
    private SigningKeyOperations signingKeys;

    @BeforeEach
    void seed() {
        TestPermissions.clear(jdbc);
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.role(jdbc, "root", "SYSTEM_ADMIN");
        TestPermissions.account(jdbc, "nobody");
    }

    @Test
    void eachSettingOpensToTheHolderOfItsOwnPermissionOnly() {
        Map<String, SettingArea> byName = areas.stream().collect(Collectors.toMap(SettingArea::name, a -> a));
        assertThat(byName).containsKeys(DELEGATED.keySet().toArray(String[]::new))
                .containsKeys(SYSTEM_ADMIN_ONLY.toArray(String[]::new));
        List<String> permissions = settingPermissions.declared().stream().map(p -> p.name()).toList();
        assertThat(permissions).containsExactlyInAnyOrderElementsOf(Set.copyOf(DELEGATED.values()));

        for (String permission : permissions) {
            String holder = "holder-" + permission;
            TestPermissions.grant(jdbc, holder, permission);
            DELEGATED.forEach((area, opens) -> {
                boolean expected = opens.equals(permission);
                assertThat(byName.get(area).mayRead(holder)).as(permission + " reads " + area).isEqualTo(expected);
                assertThat(byName.get(area).mayEdit(holder)).as(permission + " edits " + area).isEqualTo(expected);
            });
            SYSTEM_ADMIN_ONLY.forEach(area -> assertThat(byName.get(area).mayEdit(holder))
                    .as(permission + " edits " + area).isFalse());
        }
        for (String area : DELEGATED.keySet()) {
            assertThat(byName.get(area).mayEdit("root")).as("a System Admin edits " + area).isTrue();
            assertThat(byName.get(area).mayRead("nobody")).as("nobody reads " + area).isFalse();
        }
        SYSTEM_ADMIN_ONLY.forEach(area -> assertThat(byName.get(area).mayEdit("root")).isTrue());
    }

    @Test
    void aHolderChangesTheLlmSettingsAtTheScreensDoorAndAnotherPersonIsRefusedAndRecorded() {
        TestPermissions.grant(jdbc, "ada", SettingPermissions.LLM_CONFIGURE);

        String name = "Delegated " + UUID.randomUUID();
        llm.createProvider("ada", new LlmSettingsApi.ProviderSave(name, "vllm", null, null));
        assertThat(providers(name)).isEqualTo(1);

        assertThatThrownBy(() -> llm.createProvider("nobody",
                new LlmSettingsApi.ProviderSave(name + " 2", "vllm", null, null))).isInstanceOf(SystemAdmins.Refused.class);
        assertThat(providers(name + " 2")).as("a refused try changes nothing").isZero();
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'nobody'", String.class)).containsExactly(SettingPermissions.LLM_CONFIGURE);
    }

    private long providers(String name) {
        return registry.current().providers().stream().filter(p -> p.name().equals(name)).count();
    }

    @Test
    void holdingEverySettingsPermissionDoesNotRotateTheSigningKey() {
        settingPermissions.declared().forEach(p -> TestPermissions.grant(jdbc, "ada", p.name()));

        assertThatThrownBy(() -> signingKeys.rotate("ada")).isInstanceOf(SystemAdmins.Refused.class);
    }
}
