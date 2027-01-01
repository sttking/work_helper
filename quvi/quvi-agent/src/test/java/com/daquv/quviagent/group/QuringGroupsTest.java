package com.daquv.quviagent.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.contract.GroupsApi;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.issuer.AccessTokens;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.support.Ids;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — a person reaches a Universe only through a Group, and Groups change only by the hands allowed: an Access
 * Admin makes them, changes their members and links them, but never gives itself a Universe that way — its own Request
 * Attributes meeting a join condition included; a System Admin only links; a Universe Admin changes the direct members
 * of a quring group reaching only its own Universes, never its own membership; anyone else reads the names of their
 * own Groups. An IdP group's name and members change only from the IdP. What a Group narrows is set only by a holder of
 * the Group restriction permission. A Group gives no role. A Universe Admin reads the accounts that share a Universe
 * with it. Kept Request Attributes are set by an Access Admin, never under a name a token already carries nor over a
 * name the IdP gives in any spelling, and every token carries them as top-level claims. A Signup Code carries quring
 * groups only, and the account it admits is their direct member; a Universe Admin issues one into its own Universe
 * only, whichever Groups it names, and reads and revokes the codes it may issue, also once their Groups reach no
 * Universe. Every change is an audit line.
 *
 * Rule: AR-I10, BND-I3, PID-I8, PID-I20, PID-I24, PID-I25, PID-I27, PID-I29, PID-I31, PID-C1
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.signup-enabled=true"})
@AutoConfigureMockMvc
class QuringGroupsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PASSWORD = "pw-groups-4d1f2a";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private PersonRuns personRuns;
    @Autowired
    private AccessTokens accessTokens;
    @Autowired
    private Accounts accounts;
    @Autowired
    private KeptAttributes attributes;

    private final Map<String, String> tokens = new HashMap<>();

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role", "quvi_custom_role_member",
                "quvi_user_second_factor", "quvi_user_recovery_code", "quvi_login_session",
                "quring_audit_log", "quvi_signup_code")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        // root 는 Access Admin, sam 은 System Admin, dana 는 Universe 7 의 Universe Admin, ada·eve·fay 는 역할이 없다.
        user("root");
        role("root", "ACCESS_ADMIN");
        user("sam");
        role("sam", "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "sam");
        user("dana");
        role("dana", "UNIVERSE_ADMIN");
        GroupRows.reach(jdbc, "dana", 7);
        user("ada");
        user("eve");
        GroupRows.reach(jdbc, "eve", 7);
        user("fay");
        GroupRows.reach(jdbc, "fay", 8);
        GroupRows.clearUniverses(jdbc);
        GroupRows.universe(jdbc, 7);
    }

    @AfterEach
    void clearUniverses() {
        GroupRows.clearUniverses(jdbc);
    }

    @Test
    void groupsChangeOnlyByTheHandsAllowedAndAGroupGivesNoRole() throws Exception {
        String root = token("root");
        JsonNode made = body(send(root, "/api/admin/groups", Map.of("name", "Sales")));
        assertShape(GroupsApi.Group.class, made);
        String sales = made.path("id").asText();
        assertThat(made.path("source").asText()).isEqualTo("QURING");

        for (String who : List.of("sam", "dana", "ada")) {
            assertThat(send(token(who), "/api/admin/groups", Map.of("name", "Mine")).getStatus()).as(who)
                    .isEqualTo(403);
            assertThat(send(token(who), "/api/admin/groups/" + sales + "/delete", null).getStatus()).as(who)
                    .isEqualTo(403);
        }
        // System Admin 은 잇기만 한다.
        assertThat(send(token("sam"), "/api/admin/groups/" + sales + "/universes", Map.of("universeIds", List.of(7)))
                .getStatus()).isEqualTo(200);
        assertThat(send(token("sam"), "/api/admin/groups/" + sales + "/members", Map.of("add", List.of("ada")))
                .getStatus()).isEqualTo(403);
        assertThat(send(token("ada"), "/api/admin/groups/" + sales + "/universes", Map.of("universeIds", List.of(9)))
                .getStatus()).isEqualTo(403);

        // Universe Admin 은 자기 Universe 에만 닿는 Group 의 직접 구성원을 바꾸되, 자기는 아니다.
        assertThat(send(token("dana"), "/api/admin/groups/" + sales + "/members", Map.of("add", List.of("ada")))
                .getStatus()).isEqualTo(200);
        assertThat(send(token("dana"), "/api/admin/groups/" + sales + "/members", Map.of("remove", List.of("dana")))
                .getStatus()).isEqualTo(403);
        assertThat(body(read(token("ada"), "/api/me")).path("universeIds").toString()).isEqualTo("[7]");
        assertThat(roles(runToken("ada"))).as("a Group gives no role").isEmpty();
        assertThat(send(root, "/api/admin/groups/" + sales + "/universes", Map.of("universeIds", List.of(7, 8)))
                .getStatus()).isEqualTo(200);
        assertThat(send(token("dana"), "/api/admin/groups/" + sales + "/members", Map.of("add", List.of("eve")))
                .getStatus()).as("the Group now reaches a Universe that is not dana's").isEqualTo(403);

        // 그 밖의 사람은 자기 Group 의 이름만 읽는다.
        JsonNode adas = body(read(token("ada"), "/api/admin/groups"));
        assertThat(adas.path("items")).hasSize(1);
        assertThat(adas.path("items").get(0).path("name").asText()).isEqualTo("Sales");
        assertThat(adas.path("items").get(0).has("members")).isFalse();
        assertThat(body(read(token("dana"), "/api/admin/groups")).path("items")).extracting(n -> n.path("name")
                .asText()).contains("Sales", "Universe 7").doesNotContain("Universe 8");

        assertThat(send(root, "/api/admin/groups/" + sales + "/delete", null).getStatus()).isEqualTo(204);
        assertThat(body(read(token("ada"), "/api/me")).path("universeIds").toString()).isEqualTo("[]");
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'GROUP_CHANGED'"
                + " AND target = ?", String.class, "group:" + sales))
                .containsExactlyInAnyOrder("create", "universes", "members", "universes", "delete");
    }

    @Test
    void anAccessAdminNeverGivesItselfAUniverseThroughAGroup() throws Exception {
        String root = token("root");
        String sales = body(send(root, "/api/admin/groups", Map.of("name", "Sales"))).path("id").asText();
        assertThat(send(root, "/api/admin/groups/" + sales + "/universes", Map.of("universeIds", List.of(7)))
                .getStatus()).isEqualTo(200);
        assertThat(send(root, "/api/admin/groups/" + sales + "/members", Map.of("add", List.of("root")))
                .getStatus()).isEqualTo(403);

        String plain = body(send(root, "/api/admin/groups", Map.of("name", "Readers"))).path("id").asText();
        assertThat(send(root, "/api/admin/groups/" + plain + "/members", Map.of("add", List.of("root")))
                .getStatus()).as("a Group reaching no Universe adds none").isEqualTo(200);
        assertThat(send(root, "/api/admin/groups/" + plain + "/universes", Map.of("universeIds", List.of(8)))
                .getStatus()).as("linking a Universe to its own Group").isEqualTo(403);

        // 자기 속성으로 가입 조건을 채우는 것도 자기를 Group 에 넣는 것이다.
        String north = body(send(root, "/api/admin/groups", Map.of("name", "North",
                "joinCondition", "{{region}} IN ('north')"))).path("id").asText();
        send(token("sam"), "/api/admin/groups/" + north + "/universes", Map.of("universeIds", List.of(11)));
        assertThat(send(root, "/api/admin/users/root/attributes", Map.of("name", "region", "value", "north"))
                .getStatus()).as("its own Request Attribute that meets a join condition").isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb ="
                + " 'REQUEST_ATTRIBUTE_REFUSED' AND actor = 'root' AND target = 'user:root'", Integer.class))
                .isEqualTo(1);
        assertThat(send(root, "/api/admin/users/root/attributes", Map.of("name", "region", "value", "south"))
                .getStatus()).as("one that meets none").isEqualTo(200);
        assertThat(send(root, "/api/admin/users/ada/attributes", Map.of("name", "region", "value", "north"))
                .getStatus()).as("another account's").isEqualTo(200);
        assertThat(body(read(token("ada"), "/api/me")).path("universeIds").toString()).isEqualTo("[11]");
        assertThat(body(read(root, "/api/me")).path("universeIds").toString()).isEqualTo("[]");
    }

    // 대소문자를 가리지 않는 DB 에서는 다른 표기의 id 도 같은 계정을 찾는다 — 자기 id 를 달리 적어 자기 구성원 자격을 바꾸지 못한다.
    @Test
    void anAccountNamedInAnotherLetterCaseIsTheAccountTheDatabaseFinds() throws Exception {
        String root = token("root");
        String dana = token("dana");
        long sevens = GroupRows.group(jdbc, "Sevens", 7L);
        String members = "/api/admin/groups/" + sevens + "/members";
        userIds("VARCHAR_IGNORECASE(100)");
        try {
            assertThat(send(root, members, Map.of("add", List.of("ROOT"))).getStatus())
                    .as("an Access Admin gaining a Universe").isEqualTo(403);
            assertThat(send(dana, members, Map.of("add", List.of("DANA"))).getStatus())
                    .as("a Universe Admin adding itself").isEqualTo(403);
            assertThat(send(dana, members, Map.of("remove", List.of("DANA"))).getStatus())
                    .as("a Universe Admin removing itself").isEqualTo(403);

            assertThat(body(send(root, members, Map.of("add", List.of("ADA", "ada")))).path("members").toString())
                    .as("kept once, as the account's own id").isEqualTo("[\"ada\"]");
            GroupRows.member(jdbc, sevens, "EVE");
            assertThat(body(send(root, members, Map.of("add", List.of("eve")))).path("members"))
                    .as("already a member under another spelling").hasSize(2);
            assertThat(body(send(root, members, Map.of("remove", List.of("Ada", "eve")))).path("members")).isEmpty();
        } finally {
            userIds("VARCHAR(100)");
        }
    }

    @Test
    void anAccessAdminWhoIsAlsoASystemAdminNeverLinksAUniverseToItsOwnGroupToGainIt() throws Exception {
        user("max");
        role("max", "ACCESS_ADMIN");
        role("max", "SYSTEM_ADMIN");
        GroupRows.reach(jdbc, "max", 7);
        String max = token("max");
        String own = body(send(max, "/api/admin/groups", Map.of("name", "Own"))).path("id").asText();
        assertThat(send(max, "/api/admin/groups/" + own + "/members", Map.of("add", List.of("max"))).getStatus())
                .isEqualTo(200);
        assertThat(send(max, "/api/admin/groups/" + own + "/universes", Map.of("universeIds", List.of(7, 8)))
                .getStatus()).as("a Universe it does not reach").isEqualTo(403);
        assertThat(body(read(max, "/api/me")).path("universeIds").toString()).isEqualTo("[7]");
        assertThat(send(max, "/api/admin/groups/" + own + "/universes", Map.of("universeIds", List.of(7)))
                .getStatus()).as("a Universe it already reaches").isEqualTo(200);

        String others = body(send(max, "/api/admin/groups", Map.of("name", "Others"))).path("id").asText();
        assertThat(send(max, "/api/admin/groups/" + others + "/universes", Map.of("universeIds", List.of(8)))
                .getStatus()).as("a Group it is not a member of").isEqualTo(200);
    }

    @Test
    void anIdpGroupsNameAndMembersChangeOnlyFromTheIdp() throws Exception {
        long idp = Ids.newLong();
        jdbc.update("INSERT INTO quring_group (group_id, group_nm, source_cd, idp_key, created_by, created_at,"
                + " updated_by, updated_at) VALUES (?, 'Directory', 'IDP', 'dir-1', 'idp', CURRENT_TIMESTAMP, 'idp',"
                + " CURRENT_TIMESTAMP)", idp);
        jdbc.update("INSERT INTO quring_group_member (group_id, user_id, source_cd, added_by, added_at)"
                + " VALUES (?, 'ada', 'SCIM', 'idp', CURRENT_TIMESTAMP)", idp);
        // quring group 이 세는 것은 직접 넣은 줄뿐이다 — IdP 가 넣은 줄은 IdP group 에서만 센다.
        jdbc.update("INSERT INTO quring_group_member (group_id, user_id, source_cd, added_by, added_at)"
                + " VALUES (?, 'ada', 'DIRECT', 'x', CURRENT_TIMESTAMP)", idp);
        String root = token("root");
        assertThat(send(root, "/api/admin/groups/" + idp, Map.of("name", "Renamed")).getStatus()).isEqualTo(409);
        assertThat(send(root, "/api/admin/groups/" + idp + "/members", Map.of("add", List.of("eve"))).getStatus())
                .isEqualTo(409);
        assertThat(send(root, "/api/admin/groups/" + idp + "/universes", Map.of("universeIds", List.of(9)))
                .getStatus()).as("linking is quring's").isEqualTo(200);
        assertThat(body(read(token("ada"), "/api/me")).path("universeIds").toString()).isEqualTo("[9]");
        JsonNode listed = body(read(root, "/api/admin/groups/" + idp));
        assertThat(listed.path("members").toString()).isEqualTo("[\"ada\"]");
    }

    @Test
    void onlyAHolderOfTheGroupRestrictionPermissionSetsWhatAGroupNarrows() throws Exception {
        String sales = body(send(token("root"), "/api/admin/groups", Map.of("name", "Sales"))).path("id").asText();
        Map<String, Object> narrow = Map.of("toolsOff", List.of("ExecuteSql"), "models", List.of("m-1"),
                "toolsAsk", List.of("SaveResult"));
        assertThat(send(token("root"), "/api/admin/groups/" + sales + "/restrictions", narrow).getStatus())
                .isEqualTo(403);
        JsonNode set = body(send(token("sam"), "/api/admin/groups/" + sales + "/restrictions", narrow));
        assertThat(set.path("restrictions").path("toolsOff").toString()).isEqualTo("[\"ExecuteSql\"]");
        assertThat(set.path("restrictions").path("models").toString()).isEqualTo("[\"m-1\"]");
        assertThat(set.path("restrictions").path("toolsAsk").toString()).isEqualTo("[\"SaveResult\"]");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'root' AND target = 'quring.group-restriction.write'", Integer.class)).isEqualTo(1);

        // 바꿀 때마다 한 판 — 같은 값을 다시 저장한 것은 판이 없고, Group 을 지워 사라진 것도 바뀐 것이다.
        JsonNode again = body(send(token("sam"), "/api/admin/groups/" + sales + "/restrictions", narrow));
        assertThat(again.path("restrictions")).isEqualTo(set.path("restrictions"));
        assertThat(send(token("root"), "/api/admin/groups/" + sales + "/delete", null).getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForList("SELECT changed_by FROM quring_limit_version WHERE limit_kind = 'group-restrictions'"
                + " AND target = ? ORDER BY version_no", String.class, sales)).containsExactly("sam", "root");
    }

    @Test
    void aJoinConditionReadsKeptRequestAttributesAtEachRead() throws Exception {
        String root = token("root");
        String region = body(send(root, "/api/admin/groups", Map.of("name", "North",
                "joinCondition", "{{region}} IN ('north')"))).path("id").asText();
        send(token("sam"), "/api/admin/groups/" + region + "/universes", Map.of("universeIds", List.of(11)));
        assertThat(send(root, "/api/admin/groups", Map.of("name", "Bad", "joinCondition", "region = 'north'"))
                .getStatus()).as("a condition reads Request Attributes, not columns").isEqualTo(400);

        assertThat(body(read(token("ada"), "/api/me")).path("universeIds").toString()).isEqualTo("[]");
        send(root, "/api/admin/users/ada/attributes", Map.of("name", "region", "value", "north"));
        assertThat(body(read(token("ada"), "/api/me")).path("universeIds").toString()).isEqualTo("[11]");
        send(root, "/api/admin/users/ada/attributes", Map.of("name", "region", "value", "south"));
        assertThat(body(read(token("ada"), "/api/me")).path("universeIds").toString()).isEqualTo("[]");
    }

    @Test
    void keptRequestAttributesRideEveryTokenAsTopLevelClaimsUnderNoNameATokenAlreadyCarries() throws Exception {
        String root = token("root");
        assertThat(send(root, "/api/admin/users/ada/attributes", Map.of("name", "dept", "value", "dept-10"))
                .getStatus()).isEqualTo(200);
        assertThat(send(root, "/api/admin/users/ada/attributes", Map.of("name", "regions",
                "value", List.of("north", "east"))).getStatus()).isEqualTo(200);
        for (String name : List.of("sub", "quvi_universe_id", "Quvi-Roles", "name", "aud")) {
            MockHttpServletResponse refused = send(root, "/api/admin/users/ada/attributes",
                    Map.of("name", name, "value", "x"));
            assertThat(refused.getStatus()).as(name).isEqualTo(400);
            assertThat(body(refused).path("code").asText()).as(name).isEqualTo("attribute.reservedName");
        }
        assertThat(send(root, "/api/admin/users/ada/attributes", Map.of("name", "level", "value", Map.of("a", 1)))
                .getStatus()).as("a value is a string or a list of strings").isEqualTo(400);
        assertThat(send(token("sam"), "/api/admin/users/ada/attributes", Map.of("name", "dept", "value", "dept-11"))
                .getStatus()).as("only an Access Admin").isEqualTo(403);

        JsonNode run = claims(runToken("ada"));
        assertThat(run.path("dept").asText()).isEqualTo("dept-10");
        assertThat(texts(run.path("regions"))).containsExactly("north", "east");
        assertThat(run.path("sub").asText()).isEqualTo("ada");
        JsonNode browser = claims(token("ada").substring("Bearer ".length()));
        assertThat(browser.path("dept").asText()).isEqualTo("dept-10");

        // IdP 가 준 이름은 IdP 만 바꾼다 — 그리고 IdP 의 값이 Access Admin 의 값 위에 선다.
        jdbc.update("INSERT INTO quring_user_attribute (attribute_id, user_id, attribute_nm, attribute_value,"
                + " value_no, multi_valued, source_cd, updated_by, updated_at) VALUES (?, 'ada', 'dept', 'dept-20', 0, 0,"
                + " 'IDP', 'idp', CURRENT_TIMESTAMP)", Ids.newLong());
        MockHttpServletResponse idpGiven = send(root, "/api/admin/users/ada/attributes",
                Map.of("name", "dept", "value", "dept-30"));
        assertThat(idpGiven.getStatus()).isEqualTo(409);
        assertThat(claims(runToken("ada")).path("dept").asText()).isEqualTo("dept-20");

        assertThat(jdbc.queryForList("SELECT verb FROM quring_audit_log WHERE target = 'user:ada'"
                + " AND verb LIKE 'REQUEST_ATTRIBUTE%'", String.class)).containsOnly("REQUEST_ATTRIBUTE_CHANGED",
                "REQUEST_ATTRIBUTE_REFUSED").contains("REQUEST_ATTRIBUTE_REFUSED");
        assertNoAuditLineHolds("dept-10", "dept-11", "dept-20", "dept-30", "north", "east");
    }

    @Test
    void aNameTheIdpGivesStandsOverAnAccessAdminsOtherSpellingOfIt() throws Exception {
        String root = token("root");
        // IdP 가 주기 전에 Access Admin 이 다른 표기로 둔 값 — IdP 가 주면 물러난다.
        assertThat(send(root, "/api/admin/users/ada/attributes", Map.of("name", "deptCd", "value", "dept-10"))
                .getStatus()).isEqualTo(200);
        attributes.replaceFromIdp("ada", Map.of("dept_cd", "dept-20"));

        JsonNode run = claims(runToken("ada"));
        assertThat(run.path("dept_cd").asText()).isEqualTo("dept-20");
        assertThat(run.has("deptCd")).isFalse();
        assertThat(attributes.forJudging("ada")).containsEntry("deptcd", List.of("dept-20"));
        assertThat(attributes.forJudging(List.of("ada")).get("ada")).containsEntry("deptcd", List.of("dept-20"));
        assertThat(attributes.named(List.of("deptCd"))).as("a value that does not stand is no alias").isEmpty();

        for (String name : List.of("deptCd", "DEPT-CD")) {
            assertThat(send(root, "/api/admin/users/ada/attributes", Map.of("name", name, "value", "dept-30"))
                    .getStatus()).as(name).isEqualTo(409);
        }
        assertThatThrownBy(() -> attributes.remove("root", "ada", "deptCd"))
                .isInstanceOfSatisfying(GroupRejected.class, e -> assertThat(e.code()).isEqualTo("attribute.idpGiven"));

        attributes.replaceFromIdp("ada", Map.of());
        assertThat(claims(runToken("ada")).path("deptCd").asText()).as("the IdP no longer gives it")
                .isEqualTo("dept-10");
    }

    /**
     * 감사 줄의 모든 칸을 하나씩 본다 — 걸리면 어느 줄의 어느 칸인지 실패의 첫 줄에 남는다. 줄의 id 가 무작위 UUID 라, 찾는 값에는 16진
     * 글자({@code 0-9a-f-}) 밖의 글자가 있어야 한다: {@code d-10} 은 {@code …d-10…} 인 UUID 에 걸린다.
     */
    private void assertNoAuditLineHolds(String... values) {
        assertThat(values).as("a value a random id cannot hold").allMatch(v -> v.matches(".*[^0-9a-fA-F-].*"));
        List<Map<String, Object>> lines = jdbc.queryForList(
                "SELECT * FROM quring_audit_log WHERE verb LIKE 'REQUEST_ATTRIBUTE%'");
        assertThat(lines).isNotEmpty();
        for (Map<String, Object> line : lines) {
            line.forEach((column, held) -> assertThat(String.valueOf(held))
                    .as("a value never reaches an audit line: column %s of %s", column, line).doesNotContain(values));
        }
    }

    @Test
    void aUniverseAdminReadsTheAccountsThatShareAUniverseWithIt() throws Exception {
        JsonNode items = body(read(token("dana"), "/api/admin/users")).path("items");
        assertThat(ids(items)).containsExactly("dana", "eve");
        long both = GroupRows.group(jdbc, "Both", 7L, 8L);
        GroupRows.member(jdbc, both, "fay");
        assertThat(ids(body(read(token("dana"), "/api/admin/users")).path("items"))).containsExactly("dana", "eve",
                "fay");
        JsonNode fay = body(read(token("root"), "/api/admin/users")).path("items").get(3);
        assertThat(fay.path("universeIds").toString()).isEqualTo("[7,8]");
        assertThat(fay.path("universeId").asLong()).as("the lowest when none is chosen").isEqualTo(7L);
    }

    @Test
    void aSignupCodeCarriesQuringGroupsAndAdmitsItsPersonIntoThem() throws Exception {
        long sevens = jdbc.queryForObject("SELECT group_id FROM quring_group WHERE group_nm = 'Universe 7'",
                Long.class);
        long eights = jdbc.queryForObject("SELECT group_id FROM quring_group WHERE group_nm = 'Universe 8'",
                Long.class);
        String dana = token("dana");
        assertThat(send(dana, "/api/admin/signup-codes", Map.of("groupIds", List.of(String.valueOf(eights))))
                .getStatus()).as("a Group reaching another Universe").isEqualTo(403);
        JsonNode issued = body(send(dana, "/api/admin/signup-codes",
                Map.of("groupIds", List.of(String.valueOf(sevens)))));
        assertThat(issued.path("signupCode").path("groupIds").toString()).isEqualTo("[\"" + sevens + "\"]");
        assertThat(issued.path("signupCode").path("universeId").asLong()).isEqualTo(7L);

        long idp = Ids.newLong();
        jdbc.update("INSERT INTO quring_group (group_id, group_nm, source_cd, idp_key, created_by, created_at,"
                + " updated_by, updated_at) VALUES (?, 'Directory', 'IDP', 'dir-1', 'idp', CURRENT_TIMESTAMP, 'idp',"
                + " CURRENT_TIMESTAMP)", idp);
        assertThat(send(token("root"), "/api/admin/signup-codes", Map.of("groupIds", List.of(String.valueOf(idp)),
                "universeId", 7)).getStatus()).as("an IdP group's members come from the IdP").isEqualTo(400);

        assertThat(postJson("/api/auth/signup", Map.of("signupCode", issued.path("code").asText(), "loginId", "kim",
                "name", "Kim", "password", "pw-kim-5a5a5a")).getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group_member WHERE group_id = ?"
                + " AND user_id = 'kim' AND source_cd = 'DIRECT'", Integer.class, sevens)).isEqualTo(1);
        assertThat(claims(runToken("kim")).path("quvi_universe_id").asLong()).isEqualTo(7L);
    }

    @Test
    void aGroupLinkedToNoUniverseDoesNotLetAUniverseAdminIssueIntoAnother() throws Exception {
        List<String> unlinked = List.of(String.valueOf(GroupRows.group(jdbc, "Newcomers")));
        String dana = token("dana");
        assertThat(send(dana, "/api/admin/signup-codes", Map.of("groupIds", unlinked, "universeId", 9)).getStatus())
                .isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_signup_code", Integer.class)).isZero();

        assertThat(body(send(dana, "/api/admin/signup-codes", Map.of("groupIds", unlinked, "universeId", 7)))
                .path("signupCode").path("universeId").asLong()).as("its own Universe").isEqualTo(7L);
        assertThat(body(send(token("sam"), "/api/admin/signup-codes", Map.of("groupIds", unlinked, "universeId", 9)))
                .path("signupCode").path("universeId").asLong()).as("a System Admin assigns to any").isEqualTo(9L);
    }

    @Test
    void aUniverseAdminReadsAndRevokesItsCodeWhoseGroupsReachNoUniverse() throws Exception {
        String dana = token("dana");
        long newcomers = GroupRows.group(jdbc, "Newcomers");
        long team = GroupRows.group(jdbc, "Team", 7L);
        String neverLinked = body(send(dana, "/api/admin/signup-codes",
                Map.of("groupIds", List.of(String.valueOf(newcomers)), "universeId", 7))).path("signupCode").path("id")
                .asText();
        String unlinkedLater = body(send(dana, "/api/admin/signup-codes",
                Map.of("groupIds", List.of(String.valueOf(team))))).path("signupCode").path("id").asText();
        assertThat(send(token("root"), "/api/admin/groups/" + team + "/universes", Map.of("universeIds", List.of()))
                .getStatus()).isEqualTo(200);
        String anothers = body(send(token("sam"), "/api/admin/signup-codes",
                Map.of("groupIds", List.of(String.valueOf(newcomers)), "universeId", 9))).path("signupCode").path("id")
                .asText();

        assertThat(ids(body(read(dana, "/api/admin/signup-codes")).path("items")))
                .containsExactlyInAnyOrder(neverLinked, unlinkedLater);
        for (String own : List.of(neverLinked, unlinkedLater)) {
            MockHttpServletResponse revoked = send(dana, "/api/admin/signup-codes/" + own + "/delete", null);
            assertThat(revoked.getStatus()).isEqualTo(200);
            assertThat(body(revoked).path("state").asText()).isEqualTo("revoked");
        }
        assertThat(send(dana, "/api/admin/signup-codes/" + anothers + "/delete", null).getStatus())
                .as("a code of another Universe").isEqualTo(403);
    }

    // ===== 돕는 것 =====

    private void userIds(String type) {
        for (String table : List.of("quvi_user", "quvi_user_role", "quring_group_member")) {
            jdbc.execute("ALTER TABLE " + table + " ALTER COLUMN user_id SET DATA TYPE " + type);
        }
    }

    private void user(String id) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed,"
                + " ui_probe_allowed) VALUES (?, ?, ?, 0, 0, 0)", id, hasher.hash(PASSWORD), id);
    }

    private void role(String user, String role) {
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'test', CURRENT_TIMESTAMP)", Ids.newLong(), user, role);
    }

    private String token(String who) throws Exception {
        String held = tokens.get(who);
        if (held == null) {
            MockHttpServletResponse r = postJson("/api/auth/login", Map.of("loginId", who, "password", PASSWORD));
            assertThat(body(r).path("status").asText()).as(r.getContentAsString()).isEqualTo("signedIn");
            Cookie session = r.getCookie(AuthCookies.LOGIN);
            MockHttpServletResponse t = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
            held = "Bearer " + body(t).path("accessToken").asText();
            tokens.put(who, held);
        }
        return held;
    }

    private String runToken(String userId) {
        assertThat(personRuns.startRun(userId)).isTrue();
        return accessTokens.mint(accounts.usable(userId).orElseThrow(), "https://quring.example",
                AccessTokens.QURING_CLIENT, Duration.ofMinutes(5)).token();
    }

    private MockHttpServletResponse read(String auth, String path) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth)).andReturn().getResponse();
    }

    private MockHttpServletResponse send(String auth, String path, Object body) throws Exception {
        var request = post(path).header(HttpHeaders.AUTHORIZATION, auth);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse postJson(String path, Map<String, ?> body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)))
                .andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    private static List<String> roles(String jwt) throws IOException {
        return texts(claims(jwt).path("quvi_roles"));
    }

    private static JsonNode claims(String jwt) throws IOException {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    private static List<String> ids(JsonNode items) {
        List<String> out = new ArrayList<>();
        items.forEach(n -> out.add(n.path("id").asText()));
        return out;
    }

    private static void assertShape(Class<?> type, JsonNode body) throws Exception {
        assertThat(JSON.readTree(JSON.writeValueAsString(JSON.treeToValue(body, type)))).isEqualTo(body);
    }
}
