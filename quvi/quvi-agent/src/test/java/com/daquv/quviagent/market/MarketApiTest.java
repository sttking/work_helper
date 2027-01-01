package com.daquv.quviagent.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.apps.AppPermissions;
import com.daquv.quviagent.contract.MarketApi;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — the market's app tab at the HTTP door: anyone puts an app up without the Permission that publishes the
 * organization's apps, and only its pickers get it in their app list, under their alias when the name clashes; a pick
 * holds the revision it was made at until moved on or set to follow; a write on a revision that is no longer the latest is
 * refused; the maintainer saves and decides proposals, changes only by an accepted offer or by an admin once they left;
 * taking it down deletes its picks and frees its name; an open of a picked app is one use a day, shown to everyone;
 * deleting an account takes back the offers to it without undoing a write on the item made at the same time.
 *
 * Rule: MKT-I1, MKT-I2, MKT-I3, MKT-I4, MKT-I5, MKT-I6, MKT-I7, MKT-I8, MKT-I9, MKT-C1, MKT-C3, MKT-A1, QAP-I11
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class MarketApiTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Market market;
    @Autowired
    private PlatformTransactionManager transactions;

    private MarketCalls api;

    @BeforeEach
    void setUp() {
        MarketCalls.clean(jdbc);
        for (String p : List.of("bo", "cy", "dee")) {
            MarketCalls.person(jdbc, p);
        }
        TestPermissions.grant(jdbc, "ada", AppPermissions.APP_PUBLISH);
        api = new MarketCalls(mvc);
    }

    // 담은 앱이 남으면 그 주소가 쥐인 채라, 컨텍스트를 나눠 쓰는 앱 시험이 같은 주소에 앱을 만들지 못한다.
    @AfterEach
    void leaveNothing() {
        MarketCalls.clean(jdbc);
    }

    @Test
    void anyonePutsAnAppUp_andOnlyItsPickersHaveItInTheirAppList() throws Exception {
        String notes = api.putUpApp("bo", "notes", "<p>1</p>");

        assertThat(api.bundleOf("bo", "notes")).as("the putter follows their own app").isNotNull();
        assertThat(api.bundleOf("cy", "notes")).as("not picked, not listed").isNull();
        JsonNode item = api.itemIn("cy", notes);
        assertThat(item.path("kind").asText()).isEqualTo("APP");
        assertThat(item.path("maintainer").path("id").asText()).isEqualTo("bo");
        assertThat(MarketCalls.JSON.readTree(MarketCalls.JSON.writeValueAsString(MarketCalls.JSON.treeToValue(item,
                MarketApi.Item.class)))).as("the contract type reads it whole").isEqualTo(item);

        String board = api.ok(api.post("bo", "/api/market/apps", Map.of("app", Map.of("id", "kitchen", "name", "Kitchen",
                "icon", "utensils", "files", Map.of("index.html", "k"))))).path("id").asText();
        assertThat(api.itemIn("cy", board).path("latest").path("icon").asText()).isEqualTo("utensils");

        api.pick("cy", notes, null, 1);
        assertThat(api.bundleOf("cy", "notes")).isEqualTo(api.bundleOf("bo", "notes"));
        assertThat(api.itemIn("dee", notes).path("picks").asInt()).isEqualTo(2);
    }

    @Test
    void aMarketAppHasNoNeeds_andItsAddressIsNotAnOrganizationAppsNorAnotherItems() throws Exception {
        Map<String, Object> withNeeds = Map.of("app", Map.of("id", "x", "name", "X", "needs",
                Map.of("anyRole", List.of("SYSTEM_ADMIN")), "files", Map.of("index.html", "x")));
        MockHttpServletResponse refused = api.post("bo", "/api/market/apps", withNeeds);
        assertThat(refused.getStatus()).isEqualTo(400);
        assertThat(MarketCalls.code(refused)).isEqualTo("market.appInvalid");

        api.ok(api.post("ada", "/api/apps", MarketCalls.app("board", "Board", "b")));
        assertThat(MarketCalls.code(api.post("bo", "/api/market/apps",
                Map.of("app", MarketCalls.app("board", "B", "b"))))).isEqualTo("market.nameTaken");

        api.putUpApp("bo", "notes", "n");
        assertThat(MarketCalls.code(api.post("cy", "/api/market/apps",
                Map.of("app", MarketCalls.app("Notes", "N", "n"))))).as("ignoring case").isEqualTo("market.nameTaken");
        assertThat(api.post("ada", "/api/apps", MarketCalls.app("notes", "Notes", "n")).getStatus())
                .as("an organization app may not take a market name").isEqualTo(409);
    }

    @Test
    void aPersonPutsUpTheirOwnAppByItsId_onceAndOnlyTheirs_andTheirAppStaysAsItIs() throws Exception {
        String item = api.putUpApp("cy", "notes", "<p>1</p>");
        String own = api.ok(api.post("cy", "/api/apps/notes/copy", null)).path("id").asText();
        String before = api.bundleOf("cy", own);

        MockHttpServletResponse notTheirs = api.post("bo", "/api/market/apps", Map.of("appId", own));
        assertThat(MarketCalls.code(notTheirs)).isEqualTo("market.noSuchApp");
        assertThat(MarketCalls.code(api.post("cy", "/api/market/apps",
                Map.of("appId", own, "app", MarketCalls.app("x", "X", "x"))))).isEqualTo("market.invalidValue");

        JsonNode up = api.ok(api.post("cy", "/api/market/apps", Map.of("appId", own, "requirements", "data")));
        assertThat(up.path("name").asText()).isEqualTo(own + "-market");
        assertThat(up.path("requirements").asText()).isEqualTo("data");
        assertThat(api.bundleOf("cy", own)).as("their own app is unchanged").isEqualTo(before);
        assertThat(MarketCalls.code(api.post("cy", "/api/market/apps", Map.of("appId", own))))
                .as("the same app is not up twice").isEqualTo("market.alreadyUp");

        api.pick("bo", up.path("id").asText(), null, 1);
        assertThat(api.bundleOf("bo", own + "-market")).as("a picker opens it under its name").isNotNull();
        assertThat(api.itemIn("bo", item)).isNotNull();
    }

    @Test
    void thePersonsPicksAreTheSameIdsTheAppListShowsAndCarryNoChangeTime() throws Exception {
        api.ok(api.post("ada", "/api/apps", MarketCalls.app("board", "Board", "org")));
        api.pick("cy", api.putUpApp("bo", "boards", "b"), "board-b", 1);
        api.pick("cy", api.putUpApp("dee", "tasks", "t"), "tasks", 1);

        List<String> listed = new ArrayList<>();
        for (JsonNode app : api.ok(api.get("cy", "/api/apps")).path("items")) {
            if (app.path("id").asText().startsWith("board-") || app.path("id").asText().equals("tasks")) {
                listed.add(app.path("id").asText());
                assertThat(app.has("changedAt")).as("a market pick has no change time").isFalse();
            } else {
                assertThat(app.path("changedAt").asText()).as("an organization app has one").endsWith("Z");
            }
        }
        List<String> picked = new ArrayList<>();
        api.ok(api.get("cy", "/api/app-person")).path("picked").forEach(n -> picked.add(n.asText()));

        assertThat(picked).containsExactlyInAnyOrderElementsOf(listed).containsExactlyInAnyOrder("board-b", "tasks");
        assertThat(api.ok(api.get("bo", "/api/app-person")).path("picked")).as("the putter follows their own app").hasSize(1);
    }

    @Test
    void aPersonWhoAlreadySeesTheNamePicksUnderAnAlias() throws Exception {
        api.ok(api.post("ada", "/api/apps", MarketCalls.app("board", "Board", "org")));
        String boards = api.putUpApp("bo", "boards", "b");
        api.pick("cy", boards, "board-b", 1);
        String cysBoardB = api.bundleOf("cy", "board-b");

        String other = api.putUpApp("dee", "tasks", "t");
        MockHttpServletResponse clash = api.post("cy", "/api/market/" + other + "/pick",
                Map.of("alias", "board-b", "revision", 1));
        assertThat(clash.getStatus()).isEqualTo(409);
        assertThat(MarketCalls.code(clash)).isEqualTo("market.nameClash");
        assertThat(MarketCalls.code(api.post("cy", "/api/market/" + other + "/pick",
                Map.of("alias", "board", "revision", 1)))).as("an organization app's address").isEqualTo("market.nameClash");

        api.pick("cy", other, "tasks", 1);
        assertThat(api.bundleOf("cy", "board-b")).isEqualTo(cysBoardB);
        assertThat(api.bundleOf("cy", "tasks")).isNotNull();
        assertThat(api.bundleOf("cy", "board")).as("the organization's app keeps its address")
                .isNotEqualTo(cysBoardB);
    }

    @Test
    void aPickHoldsItsRevisionUntilMovedOnOrSetToFollow() throws Exception {
        String notes = api.putUpApp("bo", "notes", "r1");
        api.pick("cy", notes, null, 1);
        String r1 = api.bundleOf("cy", "notes");
        api.ok(api.save("bo", notes, 1, "notes", "r2"));

        assertThat(api.bundleOf("cy", "notes")).as("held at r1").isEqualTo(r1);
        assertThat(api.bundleOf("bo", "notes")).as("the putter follows").isNotEqualTo(r1);

        MockHttpServletResponse stale = api.post("cy", "/api/market/" + notes + "/pick/move", Map.of("revision", 1));
        assertThat(stale.getStatus()).isEqualTo(409);
        assertThat(MarketCalls.code(stale)).isEqualTo("market.stale");
        api.ok(api.post("cy", "/api/market/" + notes + "/pick/move", Map.of("revision", 2)));
        assertThat(api.bundleOf("cy", "notes")).isEqualTo(api.bundleOf("bo", "notes"));

        assertThat(MarketCalls.code(api.post("dee", "/api/market/" + notes + "/pick", Map.of("revision", 1))))
                .as("a pick is made only at the latest the person was shown").isEqualTo("market.stale");

        api.ok(api.post("cy", "/api/market/" + notes + "/pick/follow", Map.of("on", true)));
        api.ok(api.save("bo", notes, 2, "notes", "r3"));
        assertThat(api.bundleOf("cy", "notes")).isEqualTo(api.bundleOf("bo", "notes"));
        assertThat(api.itemIn("cy", notes).path("mine").path("follows").asBoolean()).isTrue();
    }

    @Test
    void aPickedAppIsCopiedAtTheRevisionThePickCarries_andOnlyByWhoPickedIt() throws Exception {
        String notes = api.putUpApp("bo", "notes", "r1");
        api.pick("cy", notes, "my-notes", 1);
        String held = api.bundleOf("cy", "my-notes");
        api.ok(api.save("bo", notes, 1, "notes", "r2"));

        JsonNode copy = api.ok(api.post("cy", "/api/apps/my-notes/copy", null));

        assertThat(copy.path("name").asText()).isEqualTo("NOTES (사본)");
        assertThat(copy.path("madeBy").asText()).isEqualTo("cy");
        assertThat(copy.path("visibility").asText()).isEqualTo("PERSONAL");
        assertThat(copy.path("editable").asBoolean()).isTrue();
        assertThat(api.ok(api.get("cy", "/api/app-bundles/" + copy.path("bundleHash").asText())).path("files")
                .path("index.html").asText()).as("the revision held, not the latest").isEqualTo("r1");
        assertThat(api.bundleOf("cy", "my-notes")).as("the pick stays").isEqualTo(held);
        assertThat(api.itemIn("cy", notes).path("latest").path("number").asInt()).isEqualTo(2);

        assertThat(api.post("dee", "/api/apps/my-notes/copy", null).getStatus()).as("someone else's alias").isEqualTo(404);
        assertThat(api.post("dee", "/api/apps/notes/copy", null).getStatus()).as("not picked").isEqualTo(404);
    }

    @Test
    void onlyTheMaintainerSaves_onTheLatest_andAProposalIsTakenOnlyOnTheRevisionItSaw() throws Exception {
        String notes = api.putUpApp("bo", "notes", "r1");
        assertThat(api.save("cy", notes, 1, "notes", "x").getStatus()).isEqualTo(403);
        assertThat(MarketCalls.code(api.save("bo", notes, 1, "notes", "r1"))).isEqualTo("market.unchanged");

        JsonNode proposal = api.ok(api.post("cy", "/api/market/" + notes + "/proposals",
                Map.of("base", 1, "note", "fix", "app", MarketCalls.app("notes", "NOTES", "cy's"))));
        assertThat(proposal.path("number").asInt()).isEqualTo(1);
        assertThat(proposal.path("state").asText()).isEqualTo("OPEN");

        api.ok(api.save("bo", notes, 1, "notes", "r2"));
        assertThat(MarketCalls.code(api.save("bo", notes, 1, "notes", "again"))).isEqualTo("market.stale");
        assertThat(MarketCalls.code(api.post("bo", "/api/market/" + notes + "/proposals/1/take", null)))
                .isEqualTo("market.stale");

        api.ok(api.post("cy", "/api/market/" + notes + "/proposals/1/withdraw", null));
        api.ok(api.post("cy", "/api/market/" + notes + "/proposals",
                Map.of("base", 2, "app", MarketCalls.app("notes", "NOTES", "cy's on r2"))));
        JsonNode taken = api.ok(api.post("bo", "/api/market/" + notes + "/proposals/2/take", null));
        assertThat(taken.path("latest").path("number").asInt()).isEqualTo(3);
        assertThat(taken.path("latest").path("proposal").asInt()).isEqualTo(2);

        JsonNode proposals = api.ok(api.get("dee", "/api/market/" + notes + "/proposals")).path("items");
        assertThat(proposals.get(0).path("state").asText()).isEqualTo("TAKEN");
        assertThat(proposals.get(1).path("state").asText()).isEqualTo("WITHDRAWN");
        assertThat(api.ok(api.get("dee", "/api/market/" + notes + "/revisions")).path("items")).hasSize(3);
    }

    @Test
    void theMaintainerChangesByAnAcceptedOffer_orByAnAdminOnlyOnceTheyLeft() throws Exception {
        String notes = api.putUpApp("bo", "notes", "r1");
        api.ok(api.post("bo", "/api/market/" + notes + "/handover", Map.of("to", "cy")));
        assertThat(MarketCalls.code(api.post("dee", "/api/market/" + notes + "/handover/answer",
                Map.of("accept", true)))).isEqualTo("market.noOffer");
        api.ok(api.post("cy", "/api/market/" + notes + "/handover/answer", Map.of("accept", true)));
        assertThat(api.itemIn("dee", notes).path("maintainer").path("id").asText()).isEqualTo("cy");
        assertThat(api.save("bo", notes, 1, "notes", "x").getStatus()).isEqualTo(403);

        assertThat(MarketCalls.code(api.post("ada", "/api/market/" + notes + "/maintainer", Map.of("to", "dee"))))
                .isEqualTo("market.maintainerHere");
        MarketCalls.leaves(jdbc, "cy");
        assertThat(api.itemIn("dee", notes).path("maintainer").path("left").asBoolean()).isTrue();
        assertThat(api.post("bo", "/api/market/" + notes + "/maintainer", Map.of("to", "dee")).getStatus())
                .as("only an admin sets one").isEqualTo(403);
        api.ok(api.post("ada", "/api/market/" + notes + "/maintainer", Map.of("to", "dee")));
        assertThat(api.itemIn("bo", notes).path("maintainer").path("id").asText()).isEqualTo("dee");
    }

    @Test
    void deletingTheOfferedAccountKeepsARevisionSavedMeanwhile() throws Exception {
        String notes = api.putUpApp("bo", "notes", "r1");
        api.ok(api.post("bo", "/api/market/" + notes + "/handover", Map.of("to", "cy")));

        whileCyIsDeleted(notes, () -> market.save("bo", Long.parseLong(notes), 1, null,
                MarketCalls.app("notes", "NOTES", "r2"), null, null));

        JsonNode item = api.itemIn("dee", notes);
        assertThat(item.path("latest").path("number").asInt()).isEqualTo(2);
        assertThat(offeredTo(notes)).as("the offer is taken back").isNull();
        api.ok(api.save("bo", notes, 2, "notes", "r3"));
    }

    @Test
    void deletingTheOfferedAccountKeepsTheItemTakenDownMeanwhile() throws Exception {
        String notes = api.putUpApp("bo", "notes", "r1");
        api.pick("cy", notes, null, 1);
        api.ok(api.post("bo", "/api/market/" + notes + "/handover", Map.of("to", "cy")));

        whileCyIsDeleted(notes, () -> market.takeDown("bo", Long.parseLong(notes)));

        assertThat(api.itemIn("dee", notes)).as("it stays down").isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_market_pick WHERE item_id = ?", Integer.class,
                Long.valueOf(notes))).isZero();
    }

    /** 항목을 먼저 쥔 쓰기가 끝나기 전에 cy 의 계정 삭제가 들어와 기다린다. */
    private void whileCyIsDeleted(String item, Runnable write) throws Exception {
        CompletableFuture<Void> deletion = new TransactionTemplate(transactions).execute(status -> {
            jdbc.update("UPDATE quring_market_item SET updated_at = updated_at WHERE item_id = ?", Long.valueOf(item));
            CompletableFuture<Void> running = CompletableFuture.runAsync(() -> market.accountDeleted("cy"));
            assertThatThrownBy(() -> running.get(500, TimeUnit.MILLISECONDS)).as("it waits for the item")
                    .isInstanceOf(TimeoutException.class);
            write.run();
            return running;
        });
        deletion.get(30, TimeUnit.SECONDS);
    }

    private String offeredTo(String item) {
        return jdbc.queryForObject("SELECT offered_to FROM quring_market_item WHERE item_id = ?", String.class,
                Long.valueOf(item));
    }

    @Test
    void takingDownDeletesThePicks_freesTheName_andAPutUpAgainIsANewItem() throws Exception {
        String notes = api.putUpApp("bo", "notes", "r1");
        api.pick("cy", notes, null, 1);
        assertThat(api.post("cy", "/api/market/" + notes + "/delete", null).getStatus()).isEqualTo(403);
        assertThat(api.post("bo", "/api/market/" + notes + "/delete", null).getStatus()).isEqualTo(204);

        assertThat(api.bundleOf("cy", "notes")).isNull();
        assertThat(api.itemIn("cy", notes)).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_market_revision WHERE item_id = ?",
                Integer.class, Long.valueOf(notes))).as("its history stays").isEqualTo(1);

        String again = api.putUpApp("dee", "notes", "other");
        assertThat(again).isNotEqualTo(notes);
        assertThat(api.bundleOf("cy", "notes")).as("the old picks do not come back").isNull();
    }

    @Test
    void anOpenOfAPickedAppIsOneUseADay_shownToEveryoneByPerson() throws Exception {
        String notes = api.putUpApp("bo", "notes", "r1");
        api.pick("cy", notes, null, 1);
        assertThat(api.post("cy", "/api/apps/notes/opens", null).getStatus()).isEqualTo(204);
        assertThat(api.post("cy", "/api/apps/notes/opens", null).getStatus()).isEqualTo(204);
        assertThat(api.post("dee", "/api/apps/notes/opens", null).getStatus()).as("not picked: nothing counted")
                .isEqualTo(204);

        JsonNode uses = api.itemIn("dee", notes).path("uses");
        assertThat(uses).hasSize(1);
        assertThat(uses.get(0).path("person").path("id").asText()).isEqualTo("cy");
        assertThat(uses.get(0).path("count").asLong()).isEqualTo(1);
    }

    @Test
    void everyWriteAndRefusalLeavesOneLine_withoutTheContent() throws Exception {
        String notes = api.putUpApp("bo", "notes", "SECRET-HTML");
        api.post("cy", "/api/market/" + notes + "/delete", null);

        List<Map<String, Object>> lines = jdbc.queryForList("SELECT verb, target, reason, allowed FROM"
                + " quring_audit_log WHERE verb LIKE 'MARKET%' ORDER BY logged_at");
        assertThat(lines).extracting(l -> l.get("VERB") + " " + l.get("REASON"))
                .contains("MARKET_CHANGED put-up", "MARKET_REFUSED auth.forbidden");
        assertThat(lines.toString()).doesNotContain("SECRET-HTML");
    }
}
