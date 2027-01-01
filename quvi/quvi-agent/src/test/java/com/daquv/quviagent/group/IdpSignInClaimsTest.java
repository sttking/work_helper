package com.daquv.quviagent.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.IdpIdentities;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.issuer.AccessTokens;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.support.Ids;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — at each IdP sign-in the account's claim memberships become exactly the Groups its ID token names in the
 * deployment's group claim, a value no Group has yet becoming an IdP group of that name and a SCIM group named the same
 * being the same Group; the claims the deployment maps become kept Request Attributes, replaced at each sign-in, while
 * what SCIM gave stays; nothing unmapped is kept. With no group claim and no mapping a sign-in gives nothing, and taking
 * them away takes away at the next sign-in what an earlier one gave.
 *
 * Rule: PID-I28, PID-I29
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.signup-enabled=true"})
@AutoConfigureMockMvc
class IdpSignInClaimsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private IdpIdentities identities;
    @Autowired
    private IdpMappings mappings;
    @Autowired
    private IdpGroups idpGroups;
    @Autowired
    private Memberships memberships;
    @Autowired
    private KeptAttributes attributes;
    @Autowired
    private PersonRuns personRuns;
    @Autowired
    private AccessTokens accessTokens;
    @Autowired
    private Accounts accounts;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quring_audit_log",
                "quring_idp_attribute_mapping", "quring_deployment_setting")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        for (String id : List.of("root", "ada")) {
            jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed,"
                    + " ui_probe_allowed) VALUES (?, '', ?, 0, 0, 0)", id, id);
        }
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by, granted_at)"
                + " VALUES (?, 'root', 'ACCESS_ADMIN', 'DIRECT', 'test', CURRENT_TIMESTAMP)", Ids.newLong());
    }

    @Test
    void withNoGroupClaimAndNoMappingASignInGivesNothing() throws Exception {
        identities.signedIn("ada", claims("{\"groups\":[\"g-sales\"],\"dept\":\"d-1\"}"));

        assertThat(count("SELECT COUNT(*) FROM quring_group")).isZero();
        assertThat(count("SELECT COUNT(*) FROM quring_group_member")).isZero();
        assertThat(attributes.claims("ada")).isEmpty();
    }

    @Test
    void eachSignInReplacesTheClaimGroupsAndTheMappedClaims() throws Exception {
        configure("groups", List.of(line("dept", "dept"), line("regions", "regions")), List.of());

        identities.signedIn("ada", claims("{\"groups\":[\"g-sales\",\"g-ops\"],\"dept\":\"d-1\","
                + "\"regions\":[\"north\",\"east\"],\"title\":\"not mapped\"}"));
        long sales = groupKeyed("g-sales");
        assertThat(jdbc.queryForObject("SELECT group_nm || ' ' || source_cd FROM quring_group"
                + " WHERE group_id = ?", String.class, sales)).isEqualTo("g-sales IDP");
        assertThat(memberships.groupsOf("ada")).hasSize(2);
        assertThat(attributes.claims("ada")).containsEntry("dept", "d-1")
                .containsEntry("regions", List.of("north", "east")).doesNotContainKey("title");

        // 그 Group 에 Universe 를 이으면 그 사람의 토큰이 싣는다 — 클레임이 준 속성과 함께.
        jdbc.update("INSERT INTO quring_group_universe (group_id, universe_id) VALUES (?, 7)", sales);
        JsonNode token = tokenClaims("ada");
        assertThat(token.path("quvi_universe_id").asLong()).isEqualTo(7L);
        assertThat(token.path("dept").asText()).isEqualTo("d-1");

        // 다음 로그인이 g-sales 를 말하지 않으면 그 구성원도, 사라진 클레임의 속성도 걷힌다.
        identities.signedIn("ada", claims("{\"groups\":[\"g-ops\"],\"regions\":[\"south\"]}"));
        assertThat(memberships.universesOf("ada")).isEmpty();
        assertThat(attributes.claims("ada")).doesNotContainKey("dept").containsEntry("regions", List.of("south"));
        assertThat(count("SELECT COUNT(*) FROM quring_group WHERE idp_key = 'g-sales' AND deleted_at IS NULL"))
                .as("the Group stays; only the membership goes").isEqualTo(1);
    }

    @Test
    void aClaimedGroupAndAPushedGroupOfTheSameNameAreOneGroup_andWhatScimGaveStays() throws Exception {
        configure("roles", List.of(line("dept", "dept")), List.of(line("title", "title")));
        identities.signedIn("ada", claims("{\"roles\":\"g-ops\",\"dept\":\"d-1\"}"));
        long claimed = groupKeyed("g-ops");

        IdpGroups.Pushed pushed = idpGroups.create("Operations", "g-ops", List.of("ada"));
        assertThat(pushed.id()).isEqualTo(claimed);
        assertThat(memberships.groupsOf("ada")).containsExactly(claimed);
        assertThatThrownBy(() -> idpGroups.create("Operations again", "g-ops", List.of()))
                .as("once SCIM took the claimed Group, the same value pushed again is a duplicate")
                .isInstanceOfSatisfying(GroupRejected.class, e -> assertThat(e.code()).isEqualTo("group.idpKeyTaken"));
        assertThat(idpGroups.find(String.valueOf(claimed)).orElseThrow().members()).containsExactly("ada");

        attributes.replaceFromIdp("ada", Map.of("title", "Lead"), mappings.names(IdpMappings.Source.CLAIM));
        identities.signedIn("ada", claims("{\"roles\":[],\"dept\":\"d-2\"}"));
        assertThat(attributes.claims("ada")).containsEntry("title", "Lead").containsEntry("dept", "d-2");
        assertThat(memberships.groupsOf("ada")).as("still pushed by SCIM").containsExactly(claimed);
    }

    @Test
    void takingTheClaimAndTheMappingAwayTakesAwayWhatAnEarlierSignInGave() throws Exception {
        configure("groups", List.of(line("dept", "dept")), List.of());
        identities.signedIn("ada", claims("{\"groups\":[\"g-sales\"],\"dept\":\"d-1\"}"));
        assertThat(memberships.groupsOf("ada")).hasSize(1);

        configure(null, List.of(), List.of());
        identities.signedIn("ada", claims("{\"groups\":[\"g-sales\"],\"dept\":\"d-1\"}"));
        assertThat(memberships.groupsOf("ada")).isEmpty();
        assertThat(attributes.claims("ada")).isEmpty();
    }

    // ===== 돕는 것 =====

    private void configure(String groupClaim, List<IdpApi.AttributeMapping> claims, List<IdpApi.AttributeMapping> scim) {
        mappings.replace("root", new IdpApi.Mappings(groupClaim, scim, claims), p -> true);
    }

    private static IdpApi.AttributeMapping line(String from, String name) {
        return new IdpApi.AttributeMapping(from, name);
    }

    private long groupKeyed(String key) {
        return jdbc.queryForObject("SELECT group_id FROM quring_group WHERE idp_key = ? AND deleted_at IS NULL",
                Long.class, key);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private JsonNode tokenClaims(String userId) throws Exception {
        assertThat(personRuns.startRun(userId)).isTrue();
        String jwt = accessTokens.mint(accounts.usable(userId).orElseThrow(), "https://quring.example",
                AccessTokens.QURING_CLIENT, Duration.ofMinutes(5)).token();
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static JsonNode claims(String json) throws Exception {
        return JSON.readTree(json);
    }
}
