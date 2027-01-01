package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.contract.AppsApi;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — 사람이 가진 앱은 계정 하나가 주인이고, 주인이 연 폭만큼 읽힌다(PERSONAL 은 주인과 운영자, USERS 는 주인이 고른 쓸 수 있는
 * 계정, GROUPS 는 고른 Group 중 하나라도 구성원인 사람, ALL 은 쓸 수 있는 계정 모두). 공유는 읽기만 넓힌다 — 받은 사람은 열고 복사할 뿐 고치지
 * 못하고, 복사는 복사한 사람의 개인 앱이다. 지정 공유와 Group 공유는 주인만(Group 은 자기가 구성원인 것에 한해, 주인이 운영자면 어느 것이든),
 * ALL 은 운영자만(남의 앱도 제자리에서) 열고, 좁히는 것은 주인과 운영자가 한다. 계정이나 Group 이 지워지면 그 id 는 모든 목록에서 빠지고 빈 앱은
 * PERSONAL 로 돌아간다.
 *
 * Rule: QAP-I10, QAP-I11
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class PersonAppSharingTest {

    private static final String PREFIX = "Bearer https://idp.example/realm|";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private AppStore store;
    @Autowired
    private AppUploads uploads;
    @Autowired
    private AppSharing sharing;
    @Autowired
    private Groups groups;

    private long sales;
    private long platform;
    private long finance;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_app_mark");
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        // ada 가 주인이고 bo·cy·dee 는 다른 사람, ops 는 운영자다. eve 는 어느 Universe 에도 닿지 않는다.
        for (String id : List.of("ada", "bo", "cy", "ops")) {
            TestPermissions.account(jdbc, id);
            GroupRows.reach(jdbc, id, 1L);
        }
        TestPermissions.account(jdbc, "dee");
        GroupRows.reach(jdbc, "dee", 2L);
        TestPermissions.account(jdbc, "eve");
        TestPermissions.role(jdbc, "ops", "UNIVERSE_ADMIN");
        // Sales: ada·bo, Platform: ada·cy, Finance: dee 만 — 겹치는 구성원은 ada 다.
        sales = GroupRows.group(jdbc, "Sales");
        platform = GroupRows.group(jdbc, "Platform");
        finance = GroupRows.group(jdbc, "Finance");
        GroupRows.member(jdbc, sales, "ada");
        GroupRows.member(jdbc, sales, "bo");
        GroupRows.member(jdbc, platform, "ada");
        GroupRows.member(jdbc, platform, "cy");
        GroupRows.member(jdbc, finance, "dee");
    }

    private static String as(String id) {
        return PREFIX + id;
    }

    private MockHttpServletResponse send(String method, String path, String id, String body) throws Exception {
        var request = method.equals("GET") ? get(path) : post(path).contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "{}" : body);
        request.header(HttpHeaders.AUTHORIZATION, as(id));
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString());
    }

    /** ada 의 개인 앱 하나 — 앱을 만드는 길은 이 시험의 일이 아니라 저장소에 바로 둔다. */
    private String adasApp() {
        AppUploads.Prepared prepared = uploads.prepare("notes", new AppsApi.AppInput("notes", "Notes", null, null, null,
                null, Map.of("index.html", "<p>hi</p>"), null, null, null));
        store.putBundle(prepared.bundle());
        return store.createOwned(prepared.manifest(), prepared.bundle().hash(), "ada").id();
    }

    private List<String> listed(String id) throws Exception {
        List<String> ids = new ArrayList<>();
        body(send("GET", "/api/apps", id, null)).path("items").forEach(i -> ids.add(i.path("id").asText()));
        return ids;
    }

    private static String share(String visibility, String... users) {
        return "{\"visibility\":\"" + visibility + "\",\"sharedWith\":["
                + String.join(",", Arrays.stream(users).map(u -> "\"" + u + "\"").toList()) + "]}";
    }

    private static String shareGroups(long... groupIds) {
        return "{\"visibility\":\"GROUPS\",\"sharedWithGroups\":["
                + String.join(",", Arrays.stream(groupIds).mapToObj(g -> "\"" + g + "\"").toList()) + "]}";
    }

    @Test
    void aPersonalAppIsReadByItsOwnerAndOperatorsOnly() throws Exception {
        String id = adasApp();

        assertThat(listed("ada")).containsExactly(id);
        assertThat(listed("ops")).containsExactly(id);
        assertThat(listed("bo")).isEmpty();
        assertThat(listed("dee")).isEmpty();
        JsonNode mine = body(send("GET", "/api/apps", "ada", null)).path("items").get(0);
        assertThat(mine.path("madeBy").asText()).isEqualTo("ada");
        assertThat(mine.path("visibility").asText()).isEqualTo("PERSONAL");
        assertThat(mine.path("editable").asBoolean()).isTrue();
    }

    @Test
    void anOwnerSharesToChosenAccountsAndOnlyThoseReadIt() throws Exception {
        String id = adasApp();

        MockHttpServletResponse shared = send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "bo", " bo ", "ada"));
        assertThat(shared.getStatus()).isEqualTo(200);
        assertThat(body(shared).path("visibility").asText()).isEqualTo("USERS");

        assertThat(listed("bo")).containsExactly(id);
        assertThat(listed("cy")).as("an account that was not designated").isEmpty();
        assertThat(listed("dee")).isEmpty();
        assertThat(body(send("GET", "/api/apps/" + id + "/share", "ada", null)).path("sharedWith"))
                .extracting(JsonNode::asText).containsExactly("bo");
        assertThat(send("GET", "/api/apps/" + id + "/share", "bo", null).getStatus())
                .as("the list is the owner's, recipients do not know each other").isEqualTo(404);
        JsonNode theirs = body(send("GET", "/api/apps", "bo", null)).path("items").get(0);
        assertThat(theirs.path("editable").asBoolean()).isFalse();
    }

    @Test
    void recipientsAreAnyUsableAccountOfTheDeploymentNotOnlyThoseOfOneUniverse() throws Exception {
        String id = adasApp();

        assertThat(send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "dee", "eve")).getStatus())
                .as("an account of another Universe and one that stands in none").isEqualTo(200);

        assertThat(listed("dee")).containsExactly(id);
        assertThat(listed("eve")).containsExactly(id);
        assertThat(listed("cy")).isEmpty();
    }

    @Test
    void aRecipientWithoutAUsableAccountIsRefusedAndNothingChanges() throws Exception {
        String id = adasApp();

        assertThat(send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "bo", "nobody")).getStatus())
                .isEqualTo(400);
        assertThat(listed("bo")).isEmpty();
        assertThat(store.liveApp(id).orElseThrow().visibility()).isEqualTo(AppVisibility.PERSONAL);
    }

    @Test
    void anEmptyListOrPersonalNarrowsByTheOwnerOrAnOperator() throws Exception {
        String id = adasApp();
        send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "bo"));

        assertThat(send("POST", "/api/apps/" + id + "/share", "ada", share("USERS")).getStatus()).isEqualTo(200);
        assertThat(store.liveApp(id).orElseThrow().visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_share_target", Integer.class)).isZero();

        send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "bo"));
        assertThat(send("POST", "/api/apps/" + id + "/unshare", "bo", null).getStatus())
                .as("a recipient does not narrow it").isEqualTo(403);
        assertThat(send("POST", "/api/apps/" + id + "/unshare", "ops", null).getStatus()).isEqualTo(200);
        assertThat(listed("bo")).isEmpty();
    }

    @Test
    void onlyAnOperatorSharesToAllAndDoesItInPlaceOnSomeoneElsesApp() throws Exception {
        String id = adasApp();

        assertThat(send("POST", "/api/apps/" + id + "/share", "ada", share("ALL")).getStatus())
                .as("an owner without an operator role").isEqualTo(403);
        assertThat(send("POST", "/api/apps/" + id + "/share", "bo", share("ALL")).getStatus())
                .as("a PERSONAL app does not exist to another account").isEqualTo(404);
        send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "bo"));

        MockHttpServletResponse shared = send("POST", "/api/apps/" + id + "/share", "ops", share("ALL"));

        assertThat(shared.getStatus()).isEqualTo(200);
        assertThat(body(shared).path("madeBy").asText()).as("no copy, the owner stays").isEqualTo("ada");
        assertThat(listed("cy")).containsExactly(id);
        assertThat(listed("dee")).as("every usable account, whatever Universe it stands in").containsExactly(id);
        assertThat(listed("eve")).containsExactly(id);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_share_target", Integer.class))
                .as("the designation list is cleared").isZero();
        assertThat(send("POST", "/api/apps/" + id + "/share", "cy", share("USERS", "bo")).getStatus())
                .as("only the owner designates").isEqualTo(403);
        assertThat(send("POST", "/api/apps/" + id + "/unshare", "ada", null).getStatus()).isEqualTo(200);
        assertThat(listed("cy")).isEmpty();
    }

    @Test
    void anOwnerSharesToGroupsTheyBelongToAndOnlyTheirMembersRead() throws Exception {
        String id = adasApp();

        MockHttpServletResponse shared = send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales));

        assertThat(shared.getStatus()).isEqualTo(200);
        assertThat(body(shared).path("visibility").asText()).isEqualTo("GROUPS");
        assertThat(listed("bo")).containsExactly(id);
        assertThat(listed("cy")).as("a member of another Group").isEmpty();
        assertThat(listed("dee")).isEmpty();
        assertThat(listed("ops")).as("an operator reads every app").containsExactly(id);
        JsonNode list = body(send("GET", "/api/apps/" + id + "/share", "ada", null));
        assertThat(list.path("visibility").asText()).isEqualTo("GROUPS");
        assertThat(list.path("sharedWithGroups")).extracting(JsonNode::asText).containsExactly(String.valueOf(sales));
        assertThat(list.path("sharedWith")).isEmpty();
        assertThat(send("GET", "/api/apps/" + id + "/share", "bo", null).getStatus()).isEqualTo(404);
        assertThat(body(send("GET", "/api/apps", "bo", null)).path("items").get(0).path("editable").asBoolean()).isFalse();
    }

    @Test
    void groupsOverlapAndAnyPickedGroupThatHoldsThePersonGrantsReading() throws Exception {
        String id = adasApp();

        send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales, platform));

        assertThat(listed("bo")).as("in Sales only").containsExactly(id);
        assertThat(listed("cy")).as("in Platform only").containsExactly(id);
        assertThat(listed("ada")).as("in both, listed once").containsExactly(id);
        assertThat(listed("dee")).as("in neither").isEmpty();
    }

    @Test
    void onlyTheOwnerSharesToGroupsAndOnlyAnOwnerWhoIsAnOperatorPicksOnesTheyAreNotIn() throws Exception {
        String id = adasApp();

        assertThat(send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales, finance)).getStatus())
                .as("ada is not in Finance").isEqualTo(403);
        assertThat(send("POST", "/api/apps/" + id + "/share", "ops", shareGroups(finance)).getStatus())
                .as("an operator who does not own it").isEqualTo(403);
        assertThat(store.liveApp(id).orElseThrow().visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_share_group", Integer.class)).isZero();
        assertThat(listed("dee")).isEmpty();
        assertThat(send("POST", "/api/apps/" + id + "/share", "bo", shareGroups(sales)).getStatus())
                .as("not a reader at all").isEqualTo(404);

        send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales));
        assertThat(send("POST", "/api/apps/" + id + "/share", "bo", shareGroups(sales)).getStatus())
                .as("a reader who does not own it").isEqualTo(403);

        String own = body(send("POST", "/api/apps/" + id + "/copy", "ops", null)).path("id").asText();
        assertThat(send("POST", "/api/apps/" + own + "/share", "ops", shareGroups(finance)).getStatus())
                .as("an owner who is an operator belongs to none of them").isEqualTo(200);
        assertThat(listed("dee")).containsExactly(own);
    }

    @Test
    void whatEachCallerMayPickIsTheirGroupsOrEveryGroupForAnOperator() throws Exception {
        List<String> ada = new ArrayList<>();
        body(send("GET", "/api/apps/share-groups", "ada", null)).path("items")
                .forEach(g -> ada.add(g.path("id").asText() + ":" + g.path("name").asText()));
        List<String> ops = new ArrayList<>();
        body(send("GET", "/api/apps/share-groups", "ops", null)).path("items").forEach(g -> ops.add(g.path("name").asText()));

        assertThat(ada).contains(sales + ":Sales", platform + ":Platform").doesNotContain(finance + ":Finance");
        assertThat(ops).contains("Sales", "Platform", "Finance");
    }

    @Test
    void anUnknownGroupOrAnIdThatIsNotOneIsRefusedAndNothingChanges() throws Exception {
        String id = adasApp();

        assertThat(send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales, 999L)).getStatus()).isEqualTo(400);
        assertThat(send("POST", "/api/apps/" + id + "/share", "ada",
                "{\"visibility\":\"GROUPS\",\"sharedWithGroups\":[\"sales\"]}").getStatus()).isEqualTo(400);
        assertThat(store.liveApp(id).orElseThrow().visibility()).isEqualTo(AppVisibility.PERSONAL);
    }

    @Test
    void anEmptyGroupListNarrowsAndChangingTheRangeClearsTheOtherList() throws Exception {
        String id = adasApp();
        send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales));

        send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "cy"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_share_group", Integer.class))
                .as("the Group list goes when the range is USERS").isZero();
        assertThat(listed("bo")).isEmpty();

        send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_share_target", Integer.class)).isZero();

        assertThat(send("POST", "/api/apps/" + id + "/share", "ada", shareGroups()).getStatus()).isEqualTo(200);
        assertThat(store.liveApp(id).orElseThrow().visibility()).as("an emptied list is PERSONAL").isEqualTo(AppVisibility.PERSONAL);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_share_group", Integer.class)).isZero();
    }

    @Test
    void deletingAGroupTakesItOutOfEveryAppAndAnEmptiedListReturnsToPersonal() throws Exception {
        String id = adasApp();
        send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales, platform));
        TestPermissions.account(jdbc, "root");
        TestPermissions.role(jdbc, "root", "ACCESS_ADMIN");

        groups.delete("root", String.valueOf(sales));
        assertThat(store.liveApp(id).orElseThrow().visibility()).isEqualTo(AppVisibility.GROUPS);
        assertThat(body(send("GET", "/api/apps/" + id + "/share", "ada", null)).path("sharedWithGroups"))
                .extracting(JsonNode::asText).containsExactly(String.valueOf(platform));
        assertThat(listed("bo")).as("Sales is gone, and bo is in no other picked Group").isEmpty();
        assertThat(listed("cy")).containsExactly(id);

        groups.delete("root", String.valueOf(platform));
        assertThat(store.liveApp(id).orElseThrow().visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_share_group", Integer.class)).isZero();
        assertThat(listed("cy")).isEmpty();
    }

    @Test
    void anAppWhoseOwnerIsGoneIsDeletedWhenItsLastGroupIsDeleted() throws Exception {
        String id = adasApp();
        send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales));
        jdbc.update("UPDATE quvi_user SET deleted_at = CURRENT_TIMESTAMP WHERE user_id = 'ada'");
        sharing.accountDeleted("ada");
        assertThat(store.liveApp(id)).as("members still use a shared app of a deleted owner").isPresent();

        sharing.groupDeleted(sales);

        assertThat(store.liveApp(id)).as("nobody can read it any more").isEmpty();
    }

    @Test
    void aRecipientOpensAndCopiesButDoesNotChangeOrDelete() throws Exception {
        String id = adasApp();
        send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "bo"));
        String change = "{\"name\":\"Mine\",\"files\":{\"index.html\":\"<p>x</p>\"}}";

        assertThat(send("POST", "/api/apps/" + id, "bo", change).getStatus()).isEqualTo(403);
        assertThat(send("POST", "/api/apps/" + id + "/delete", "bo", null).getStatus()).isEqualTo(403);
        assertThat(send("POST", "/api/apps/" + id, "cy", change).getStatus()).as("not designated").isEqualTo(404);
        assertThat(send("POST", "/api/apps/" + id + "/delete", "cy", null).getStatus()).isEqualTo(404);

        MockHttpServletResponse copied = send("POST", "/api/apps/" + id + "/copy", "bo", null);
        assertThat(copied.getStatus()).isEqualTo(200);
        JsonNode copy = body(copied);
        assertThat(copy.path("id").asText()).isNotEqualTo(id);
        assertThat(copy.path("madeBy").asText()).isEqualTo("bo");
        assertThat(copy.path("visibility").asText()).as("born PERSONAL, not shared like the original").isEqualTo("PERSONAL");
        assertThat(copy.path("name").asText()).isEqualTo("Notes (사본)");
        assertThat(listed("cy")).isEmpty();
        assertThat(send("POST", "/api/apps/" + copy.path("id").asText(), "bo", change).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/apps/" + id + "/copy", "cy", null).getStatus()).isEqualTo(404);
        assertThat(send("POST", "/api/apps/" + id + "/copy", "dee", null).getStatus()).isEqualTo(404);
    }

    @Test
    void theOwnerAndAnOperatorChangeAndDeleteWithoutTheirPublishPermission() throws Exception {
        String id = adasApp();
        TestPermissions.grant(jdbc, "cy", AppPermissions.APP_PUBLISH);
        String change = "{\"name\":\"Notes 2\",\"files\":{\"index.html\":\"<p>x</p>\"}}";

        assertThat(send("POST", "/api/apps/" + id, "cy", change).getStatus())
                .as("a publisher does not change someone's personal app").isEqualTo(404);
        assertThat(send("POST", "/api/apps/" + id, "ada", change).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/apps/" + id, "ops", change.replace("Notes 2", "Notes 3")).getStatus())
                .isEqualTo(200);
        assertThat(send("POST", "/api/apps/" + id, "ada", "{\"name\":\"N\",\"needs\":{\"anyRole\":[\"AUDITOR\"]},"
                + "\"files\":{\"index.html\":\"x\"}}").getStatus()).as("a person's app has no needs").isEqualTo(400);
        assertThat(send("POST", "/api/apps/" + id + "/delete", "ada", null).getStatus()).isEqualTo(204);
        assertThat(listed("ada")).isEmpty();
    }

    @Test
    void deletingAnAccountRemovesItFromEveryListAndAnEmptiedAppReturnsToPersonal() throws Exception {
        String id = adasApp();
        send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "bo", "cy"));

        sharing.accountDeleted("bo");
        assertThat(store.liveApp(id).orElseThrow().visibility()).isEqualTo(AppVisibility.USERS);
        assertThat(body(send("GET", "/api/apps/" + id + "/share", "ada", null)).path("sharedWith"))
                .extracting(JsonNode::asText).containsExactly("cy");

        sharing.accountDeleted("cy");
        assertThat(store.liveApp(id).orElseThrow().visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_share_target", Integer.class)).isZero();
    }

    @Test
    void anAppWhoseOwnerIsGoneIsDeletedWhenItsLastRecipientIsDeleted() throws Exception {
        String id = adasApp();
        send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "bo", "cy"));
        jdbc.update("UPDATE quvi_user SET deleted_at = CURRENT_TIMESTAMP WHERE user_id = 'ada'");

        sharing.accountDeleted("ada");
        assertThat(store.liveApp(id)).as("recipients still use a shared app of a deleted owner").isPresent();

        sharing.accountDeleted("bo");
        sharing.accountDeleted("cy");
        assertThat(store.liveApp(id)).as("nobody can read it any more").isEmpty();
    }

    @Test
    void anAppWithoutAnOwnerStaysShownByItsNeedsAndIsNotShared() throws Exception {
        TestPermissions.grant(jdbc, "ada", AppPermissions.APP_PUBLISH);
        assertThat(send("POST", "/api/apps", "ada", "{\"id\":\"org\",\"name\":\"Org\",\"files\":{\"index.html\":\"x\"}}")
                .getStatus()).isEqualTo(200);

        assertThat(listed("dee")).containsExactly("org");
        JsonNode item = body(send("GET", "/api/apps", "dee", null)).path("items").get(0);
        assertThat(item.has("madeBy") || item.has("visibility") || item.has("editable")).isFalse();
        assertThat(send("POST", "/api/apps/org/share", "ada", share("ALL")).getStatus()).isEqualTo(404);
    }

    private JsonNode only(String person) throws Exception {
        JsonNode items = body(send("GET", "/api/apps", person, null)).path("items");
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    private int hide(String person, String appId) throws Exception {
        return send("POST", "/api/app-hides", person, "{\"appId\":\"" + appId + "\"}").getStatus();
    }

    private boolean hidden(String person, String appId) throws Exception {
        for (JsonNode mark : body(send("GET", "/api/app-person", person, null)).path("marks")) {
            if (mark.path("appId").asText().equals(appId)) {
                return mark.path("hidden").asBoolean();
            }
        }
        return false;
    }

    @Test
    void anAppAnOperatorReadsOnlyByTheirRoleSaysSoUntilItIsSharedWithThem() throws Exception {
        String id = adasApp();

        assertThat(only("ops").path("byRole").asBoolean()).as("never shared with the operator").isTrue();
        assertThat(only("ada").has("byRole")).as("the owner").isFalse();

        send("POST", "/api/apps/" + id + "/share", "ada", shareGroups(sales));
        assertThat(only("ops").path("byRole").asBoolean()).as("shared with a Group they are not in").isTrue();
        assertThat(only("bo").has("byRole")).isFalse();

        send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "ops"));
        assertThat(only("ops").has("byRole")).as("shared with the operator").isFalse();

        send("POST", "/api/apps/" + id + "/share", "ops", share("ALL"));
        assertThat(only("ops").has("byRole")).as("shared with everyone").isFalse();
    }

    @Test
    void aSharedAppIsHiddenForThatPersonOnlyAndStaysHiddenWhenTheAppChanges() throws Exception {
        String id = adasApp();
        assertThat(hide("ops", id)).as("an app read only by role was not shared").isEqualTo(400);
        assertThat(hide("ada", id)).as("one's own app").isEqualTo(400);
        assertThat(hide("bo", id)).as("an app bo cannot read").isEqualTo(400);
        send("POST", "/api/apps/" + id + "/share", "ada", share("USERS", "bo", "cy"));

        assertThat(hide("bo", id)).isEqualTo(204);
        assertThat(hide("bo", id)).as("hiding again ends the same").isEqualTo(204);

        assertThat(hidden("bo", id)).isTrue();
        assertThat(hidden("cy", id)).as("another person's list").isFalse();
        assertThat(listed("bo")).as("hiding changes no sharing").containsExactly(id);
        assertThat(only("ada").path("visibility").asText()).isEqualTo("USERS");

        MockHttpServletResponse changed = send("POST", "/api/apps/" + id, "ada",
                "{\"name\":\"Notes 2\",\"files\":{\"index.html\":\"<p>2</p>\"}}");
        assertThat(changed.getStatus()).as(changed.getContentAsString()).isEqualTo(200);
        assertThat(hidden("bo", id)).as("the app changed").isTrue();

        assertThat(send("POST", "/api/app-hides/delete", "bo", "{\"appId\":\"" + id + "\"}").getStatus()).isEqualTo(204);
        assertThat(hidden("bo", id)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_mark", Integer.class))
                .as("a row that says nothing is not kept").isZero();
    }
}
