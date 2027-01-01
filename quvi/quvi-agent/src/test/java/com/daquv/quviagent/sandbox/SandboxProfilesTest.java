package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.contract.SandboxProfilesApi;
import com.daquv.quviagent.settings.SystemAdmins;

/**
 * invariant — only a System Admin registers sandbox profiles and a refused try is recorded; a profile is a name, an image
 * reference and plain environment variables, and what would reach docker as an option, collide with what the agent sets
 * or hold a second line is refused; a conversation picks a profile by name, a deleted profile takes its picks with it, and
 * a person who picks none is on the deployment's own image.
 *
 * Rule: SBX-I15
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
class SandboxProfilesTest {

    private static final String PW = "pw-sandbox-profiles-3b7d10";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private SandboxProfiles profiles;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role", "quvi_custom_role_member",
                "quvi_user_second_factor", "quvi_user_recovery_code", "quvi_login_session", "quring_audit_log",
                "quring_sandbox_profile_choice", "quring_sandbox_profile_env", "quring_sandbox_profile")) {
            jdbc.update("DELETE FROM " + t);
        }
        user("root", "SYSTEM_ADMIN", 1);
        user("acc", "ACCESS_ADMIN", 2);
    }

    private void user(String id, String role, long roleId) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, NULL, 0, 0, 0)", id, hasher.hash(PW), id);
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'root', CURRENT_TIMESTAMP)", roleId, id, role);
    }

    private static SandboxProfilesApi.ProfileSave save(String name, String image) {
        return new SandboxProfilesApi.ProfileSave(name, "for " + name, image, Map.of("A", "1"), Map.of("M", "{mirror}/x/"));
    }

    @Test
    void onlyASystemAdminReadsOrChangesTheProfilesAndARefusalIsRecorded() {
        assertThatThrownBy(() -> profiles.view("acc")).isInstanceOf(SystemAdmins.Refused.class);
        assertThatThrownBy(() -> profiles.create("acc", save("java", "acme/java:1"))).isInstanceOf(SystemAdmins.Refused.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE reason = 'NOT_HELD'", Integer.class))
                .isEqualTo(2);
        assertThat(profiles.view("root").profiles()).isEmpty();
    }

    @Test
    void aProfileIsSavedWholeChangedAndDeletedAndTheChangeIsRecordedWithoutValues() {
        SandboxProfilesApi.Profile made = profiles.create("root", save("java", "acme/java:1")).profiles().get(0);
        assertThat(made.env()).containsEntry("A", "1");
        assertThat(made.mirrorEnv()).containsEntry("M", "{mirror}/x/");

        profiles.update("root", made.id(), new SandboxProfilesApi.ProfileSave("java", "", "acme/java:2", Map.of(), Map.of()));
        SandboxProfilesApi.Profile changed = profiles.view("root").profiles().get(0);
        assertThat(changed.image()).isEqualTo("acme/java:2");
        assertThat(changed.env()).isEmpty();
        assertThat(changed.mirrorEnv()).isEmpty();

        profiles.delete("root", made.id());
        assertThat(profiles.view("root").profiles()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_sandbox_profile_env", Integer.class)).isZero();
        List<String> audit = jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE target LIKE 'setting:sandbox-profile:%'",
                String.class);
        assertThat(audit).containsExactlyInAnyOrder("created", "changed", "deleted");
    }

    @Test
    void whatCouldReachDockerAsAnOptionOrCollideWithTheAgentsOwnIsRefused() {
        assertThatThrownBy(() -> profiles.create("root", save("x", "--privileged"))).isInstanceOf(SandboxProfiles.Rejected.class);
        assertThatThrownBy(() -> profiles.create("root", save("x", "img with space"))).isInstanceOf(SandboxProfiles.Rejected.class);
        assertThatThrownBy(() -> profiles.create("root", save("Bad Name", "img:1"))).isInstanceOf(SandboxProfiles.Rejected.class);
        for (String reserved : List.of("HOME", "DOCKER_HOST", "QUVI_X")) {
            assertThatThrownBy(() -> profiles.create("root", new SandboxProfilesApi.ProfileSave("x", "", "img:1",
                    Map.of(reserved, "v"), Map.of()))).as(reserved).isInstanceOf(SandboxProfiles.Rejected.class);
        }
        assertThatThrownBy(() -> profiles.create("root", new SandboxProfilesApi.ProfileSave("x", "", "img:1",
                Map.of("A", "line1\nline2"), Map.of()))).isInstanceOf(SandboxProfiles.Rejected.class);
        assertThatThrownBy(() -> profiles.create("root", new SandboxProfilesApi.ProfileSave("x", "", "img:1",
                Map.of("A", "1"), Map.of("A", "2")))).isInstanceOf(SandboxProfiles.Rejected.class);
        assertThat(profiles.view("root").profiles()).isEmpty();
    }

    @Test
    void twoProfilesCannotShareAName() {
        profiles.create("root", save("java", "acme/java:1"));
        assertThatThrownBy(() -> profiles.create("root", save("java", "acme/other:1"))).isInstanceOf(SandboxProfiles.Rejected.class);
    }

    @Test
    void aConversationPicksByNameAndAPersonWhoPicksNoneIsOnTheDeploymentsImage() {
        profiles.create("root", save("java", "acme/java:1"));
        profiles.create("root", save("py", "acme/py:1"));

        assertThat(profiles.profileOf("s1")).isEmpty();
        profiles.choose("s1", "java");
        profiles.choose("s2", "py");
        assertThat(profiles.profileOf("s1")).get().extracting(SandboxProfile::image).isEqualTo("acme/java:1");
        assertThat(profiles.profileOf("s2")).get().extracting(SandboxProfile::image).isEqualTo("acme/py:1");
        assertThat(profiles.offered("s1").profiles()).extracting(SandboxProfilesApi.Option::name).containsExactly("java", "py");
        assertThat(profiles.offered("s1").chosen()).isEqualTo("java");
        assertThatThrownBy(() -> profiles.choose("s1", "nope")).isInstanceOf(SandboxProfiles.Rejected.class);

        profiles.choose("s1", "");
        assertThat(profiles.profileOf("s1")).isEmpty();
        assertThat(profiles.offered("s1").chosen()).isNull();
    }

    @Test
    void deletingAProfileReturnsItsConversationsToTheDefaultAndAConversationForgottenLeavesNoRow() {
        SandboxProfilesApi.Profile java = profiles.create("root", save("java", "acme/java:1")).profiles().get(0);
        profiles.choose("s1", "java");
        profiles.choose("s2", "java");
        assertThat(profiles.view("root").profiles().get(0).conversations()).isEqualTo(2);

        profiles.forget("s2");
        assertThat(profiles.view("root").profiles().get(0).conversations()).isEqualTo(1);

        profiles.delete("root", java.id());
        assertThat(profiles.profileOf("s1")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_sandbox_profile_choice", Integer.class)).isZero();
    }
}
