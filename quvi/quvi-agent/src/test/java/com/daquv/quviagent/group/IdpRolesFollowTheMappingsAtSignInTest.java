package com.daquv.quviagent.group;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.IdpIdentities;
import com.daquv.quviagent.account.RoleIdpMappings;
import com.daquv.quviagent.contract.PeopleApi;
import com.daquv.quviagent.support.Ids;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — the roles an account holds through the IdP are, after each sign-in, exactly those of the mapping lines its ID
 * token satisfies: a claim that is gone and a line that is gone both take the role away, a role an Access Admin gave stays,
 * a deployment-wide role never comes, and a line written on quvi-data's screens is met by the same claims it was met by
 * there. The preview judges every one of these the same. The Audit Log names the IdP, not the person signing in, as what
 * set them.
 *
 * Rule: PID-I3, AU-I5
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.signup-enabled=true"})
@AutoConfigureMockMvc
class IdpRolesFollowTheMappingsAtSignInTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private IdpIdentities identities;
    @Autowired
    private RoleIdpMappings mappings;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_role_idp_mapping", "quring_audit_log",
                "quring_idp_attribute_mapping", "quring_deployment_setting")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        for (String id : List.of("root", "ada")) {
            jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed,"
                    + " ui_probe_allowed) VALUES (?, '', ?, 0, 0, 0)", id, id);
        }
        give("root", "ACCESS_ADMIN");
    }

    @Test
    void theRolesAreReplacedByWhatTheTokenCarriesAndTheGivenOnesStay() throws Exception {
        give("ada", "AUDITOR");
        line("SL_EDITOR", "groups", "analysts");
        line("UNIVERSE_ADMIN", "dept", "0215");

        signIn("{\"groups\":[\"staff\",\"analysts\"],\"dept\":\"0215\"}");
        assertThat(rolesOfAda()).containsExactly("AUDITOR DIRECT", "SL_EDITOR IDP", "UNIVERSE_ADMIN IDP");

        signIn("{\"groups\":[\"staff\"],\"dept\":\"0215\"}");
        assertThat(rolesOfAda()).containsExactly("AUDITOR DIRECT", "UNIVERSE_ADMIN IDP");

        jdbc.update("DELETE FROM quvi_role_idp_mapping");
        signIn("{\"groups\":[\"analysts\"],\"dept\":\"0215\"}");
        assertThat(rolesOfAda()).as("no line gives it any more").containsExactly("AUDITOR DIRECT");

        line("SL_EDITOR", "groups", "analysts");
        signIn("{\"groups\":[\"analysts\"]}");
        signIn("{}");
        assertThat(rolesOfAda()).as("a token with no claim gives nothing").containsExactly("AUDITOR DIRECT");
    }

    @Test
    void theAuditLineNamesTheIdpAsActorAndThePersonAsTarget() throws Exception {
        line("SL_EDITOR", "groups", "analysts");

        signIn("{\"groups\":[\"analysts\"]}");

        assertThat(jdbc.query("SELECT actor, target FROM quring_audit_log WHERE verb = 'IDP_ROLES_SYNCED'",
                (rs, i) -> rs.getString(1) + " " + rs.getString(2))).containsExactly("IdP user:ada");
    }

    // quvi-data 는 화면이 이런 줄을 막기 전에 저장된 것도 로그인에서 다시 걸렀다.
    @Test
    void aStoredLineOfADeploymentWideRoleGivesNothing() throws Exception {
        line("SYSTEM_ADMIN", "groups", "ops");
        line("ACCESS_ADMIN", "groups", "ops");

        signIn("{\"groups\":[\"ops\"]}");

        assertThat(rolesOfAda()).isEmpty();
    }

    @Test
    void aLineIsMetWhateverTheSpellingOfTheClaimsNameAndThePreviewSaysTheSame() throws Exception {
        line("SL_EDITOR", "deptCd", "0215");

        for (String met : List.of("{\"deptCd\":\"0215\"}", "{\"dept_cd\":\"0215\"}", "{\"DEPT-CD\":[\"0215\"]}",
                "{\"deptcd\":[\"1\",\"0215\"]}", "{\"deptCd\":\"0215\",\"dept_cd\":\"9\"}")) {
            signIn(met);
            assertThat(rolesOfAda()).as(met).containsExactly("SL_EDITOR IDP");
            assertThat(previewed(met)).as(met).isEqualTo("takes");
        }
        for (String unmet : List.of("{\"dept_cd\":\"0216\"}", "{\"dept\":\"0215\"}", "{\"deptCd\":{\"id\":\"0215\"}}",
                "{\"dept_cd\":\"0215\",\"DEPTCD\":\"0215\"}")) {
            signIn(unmet);
            assertThat(rolesOfAda()).as(unmet).isEmpty();
            assertThat(previewed(unmet)).as(unmet).isEqualTo("noMatch");
        }
    }

    private String previewed(String claims) throws Exception {
        return mappings.preview("root", List.of(new PeopleApi.RoleIdpMapping("SL_EDITOR", "deptCd", "0215")),
                JSON.readTree(claims)).lines().get(0).result();
    }

    private void signIn(String claims) throws Exception {
        JsonNode token = JSON.readTree(claims);
        identities.signedIn("ada", token);
    }

    private void give(String userId, String role) {
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by, granted_at)"
                + " VALUES (?, ?, ?, 'DIRECT', 'test', CURRENT_TIMESTAMP)", Ids.newLong(), userId, role);
    }

    private void line(String role, String name, String value) {
        jdbc.update("INSERT INTO quvi_role_idp_mapping (role_idp_mapping_id, role_cd, attr_name, attr_value, created_by,"
                + " created_at) VALUES (?, ?, ?, ?, 'test', CURRENT_TIMESTAMP)", Ids.newLong(), role, name, value);
    }

    private List<String> rolesOfAda() {
        return jdbc.queryForList("SELECT role_cd || ' ' || source_cd FROM quvi_user_role WHERE user_id = 'ada'"
                + " ORDER BY role_cd", String.class);
    }
}
