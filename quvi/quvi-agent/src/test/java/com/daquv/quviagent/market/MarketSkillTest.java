package com.daquv.quviagent.market;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.customcontext.CustomContextPermissions;
import com.daquv.quviagent.customcontext.CustomContexts;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — the market's Skill tab: putting a Skill up moves the person's own Skill into the market; a picked Skill is
 * carried, under the picker's alias, only in the turns of its pickers and only while the deployment's personal context setting is on,
 * and picking is refused where it is off; a turn that loaded it is one use, once per turn; an admin of the Skill tab is a
 * holder of the Permission that writes the organization's Skills.
 *
 * Rule: MKT-I1, MKT-I2, MKT-I4, MKT-I7, MKT-I8, MKT-I10
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class MarketSkillTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CustomContexts contexts;
    @Autowired
    private Market market;
    @Autowired
    private AreaTools areaTools;

    private MarketCalls api;

    @BeforeEach
    void setUp() {
        MarketCalls.clean(jdbc);
        for (String p : List.of("ann", "bob", "cat")) {
            MarketCalls.person(jdbc, p);
        }
        TestPermissions.grant(jdbc, "root", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        api = new MarketCalls(mvc);
    }

    // 담은 앱이 남으면 그 주소가 쥐인 채라, 컨텍스트를 나눠 쓰는 앱 시험이 같은 주소에 앱을 만들지 못한다.
    @AfterEach
    void leaveNothing() {
        MarketCalls.clean(jdbc);
    }

    private String ownSkill(String who, String name, String body) throws Exception {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("kind", "SKILL");
        input.put("name", name);
        input.put("description", "when asked for the weekly report");
        input.put("body", body);
        return api.ok(api.post(who, "/api/custom-context/personal", input)).path("item").path("id").asText();
    }

    private String putUp(String who, String own) throws Exception {
        return api.ok(api.post(who, "/api/market/skills", Map.of("itemId", own, "requirements", "a Universe")))
                .path("id").asText();
    }

    private static List<String> marketNames(TurnCustomContext turn) {
        return turn.marketSkills().stream().map(TurnCustomContext.Item::name).toList();
    }

    @Test
    void puttingASkillUpMovesTheOwnSkill_andOnlyPickersCarryIt() throws Exception {
        String own = ownSkill("ann", "weekly", "WEEKLY-BODY");
        String weekly = putUp("ann", own);

        JsonNode mine = api.ok(api.get("ann", "/api/custom-context")).path("personal");
        assertThat(mine.toString()).as("the own Skill left for the market").doesNotContain("weekly");
        JsonNode item = api.itemIn("bob", weekly);
        assertThat(item.path("kind").asText()).isEqualTo("SKILL");
        assertThat(item.path("latest").path("body").asText()).isEqualTo("WEEKLY-BODY");

        assertThat(marketNames(contexts.forTurn("ann", 1L))).containsExactly("weekly");
        assertThat(marketNames(contexts.forTurn("bob", 1L))).as("not picked").isEmpty();
        api.pick("bob", weekly, null, 1);
        TurnCustomContext bobs = contexts.forTurn("bob", 1L);
        assertThat(marketNames(bobs)).containsExactly("weekly");
        assertThat(bobs.marketSkills().get(0).body()).isEqualTo("WEEKLY-BODY");
        assertThat(bobs.personSkills()).as("a pick is not the person's own Skill").isEmpty();
    }

    @Test
    void aPickerWhoHasTheNamePicksUnderAnAlias() throws Exception {
        String weekly = putUp("ann", ownSkill("ann", "weekly", "ANN"));
        ownSkill("bob", "Weekly", "BOB");

        MockHttpServletResponse clash = api.post("bob", "/api/market/" + weekly + "/pick", Map.of("revision", 1));
        assertThat(MarketCalls.code(clash)).isEqualTo("market.nameClash");
        api.pick("bob", weekly, "weekly-ann", 1);
        assertThat(marketNames(contexts.forTurn("bob", 1L))).containsExactly("weekly-ann");
    }

    @Test
    void peopleWithNoUniversePutUpPickAndCarryASkill() throws Exception {
        TestPermissions.account(jdbc, "new");
        TestPermissions.account(jdbc, "newer");
        String weekly = putUp("new", ownSkill("new", "weekly", "WEEKLY-BODY"));
        api.pick("newer", weekly, null, 1);

        assertThat(api.ok(api.get("newer", "/api/market")).path("skillsOpen").asBoolean()).isTrue();
        assertThat(marketNames(contexts.forTurn("newer", null))).containsExactly("weekly");
    }

    @Test
    void whereThePersonalContextSettingIsOff_aSkillIsNeitherPickedNorCarried() throws Exception {
        String weekly = putUp("ann", ownSkill("ann", "weekly", "ANN"));
        api.pick("bob", weekly, null, 1);

        MarketCalls.personalContext(jdbc, false);
        assertThat(marketNames(contexts.forTurn("bob", 1L))).isEmpty();
        assertThat(MarketCalls.code(api.post("cat", "/api/market/" + weekly + "/pick", Map.of("revision", 1))))
                .isEqualTo("market.personalContextOff");
        assertThat(api.itemIn("cat", weekly)).as("still shown").isNotNull();
        assertThat(api.ok(api.get("cat", "/api/market")).path("skillsOpen").asBoolean()).isFalse();
        assertThat(api.post("bob", "/api/market/" + weekly + "/pick/delete", null).getStatus())
                .as("taking back is always allowed").isEqualTo(200);
    }

    /** Rule: PID-I43 — the market is not there for a member of a Group that turned it off, what they picked included. */
    @Test
    void whereAGroupTurnsTheMarketOff_itsMembersNeitherOpenItNorCarryWhatTheyPicked() throws Exception {
        String weekly = putUp("ann", ownSkill("ann", "weekly", "ANN"));
        api.pick("bob", weekly, null, 1);
        long guests = GroupRows.group(jdbc, "Guests");
        GroupRows.member(jdbc, guests, "bob");
        GroupRows.restrict(jdbc, guests, "FEATURE_OFF", "MARKET");

        assertThat(api.get("bob", "/api/market").getStatus()).isEqualTo(403);
        assertThat(api.get("bob", "/api/market/" + weekly + "/revisions").getStatus()).isEqualTo(403);
        assertThat(api.post("bob", "/api/market/" + weekly + "/pick/delete", null).getStatus()).isEqualTo(403);
        assertThat(marketNames(contexts.forTurn("bob", 1L))).isEmpty();
        assertThat(areaTools.offered("bob")).doesNotContain(SettingBundle.MARKET);
        assertThat(areaTools.offered("ann")).contains(SettingBundle.MARKET);
        assertThat(api.itemIn("ann", weekly)).isNotNull();

        GroupRows.leave(jdbc, guests, "bob");
        assertThat(marketNames(contexts.forTurn("bob", 1L))).as("the pick was kept").containsExactly("weekly");
    }

    @Test
    void aTurnThatLoadedThePickIsOneUse_oncePerTurn() throws Exception {
        String weekly = putUp("ann", ownSkill("ann", "weekly", "ANN"));
        api.pick("bob", weekly, "wk", 1);

        Long carried = contexts.forTurn("bob", 1L).marketSkills().get(0).marketItemId();
        market.used("bob", "wf-1", List.of(carried, carried));
        market.used("bob", "wf-1", List.of(carried));
        assertThat(api.post("bob", "/api/market/" + weekly + "/pick/delete", null).getStatus()).isEqualTo(200);
        market.used("bob", "wf-2", List.of(carried));

        JsonNode uses = api.itemIn("cat", weekly).path("uses");
        assertThat(uses).hasSize(1);
        assertThat(uses.get(0).path("person").path("id").asText()).isEqualTo("bob");
        assertThat(uses.get(0).path("count").asLong()).as("a pick taken back during the turn keeps its use").isEqualTo(2);
    }

    @Test
    void anAdminOfTheSkillTabTakesItDown_andThePicksGoWithIt() throws Exception {
        String weekly = putUp("ann", ownSkill("ann", "weekly", "ANN"));
        api.pick("bob", weekly, null, 1);
        assertThat(api.ok(api.get("root", "/api/market")).path("adminOf").toString()).contains("SKILL")
                .doesNotContain("APP");

        assertThat(api.post("root", "/api/market/" + weekly + "/delete", null).getStatus()).isEqualTo(204);
        assertThat(marketNames(contexts.forTurn("bob", 1L))).isEmpty();
        assertThat(marketNames(contexts.forTurn("ann", 1L))).isEmpty();
    }
}
