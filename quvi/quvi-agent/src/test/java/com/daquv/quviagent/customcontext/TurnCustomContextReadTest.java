package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;


/**
 * invariant — what a turn reads from the store: the organization's items that are on, whatever the personal context
 * setting says; the person-owned items that are on of the account that opened the turn, and only while the setting of
 * the conversation's Universe (the opener's default Universe when the conversation names none) is on — never another
 * participant's, and none when no account opened it. Turning the setting off keeps the rows, so turning it back on
 * brings them back as they were. What the person is told loads follows the same setting as the turn.
 *
 * Rule: ACC-I3, ACC-I3-S, ACC-I4, ACC-I16, ACC-I27, ACC-I25, ACC-A8
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class TurnCustomContextReadTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CustomContexts contexts;

    private CustomContextApiCalls api;

    @BeforeEach
    void setUp() throws Exception {
        CustomContextApiCalls.clean(jdbc);
        CustomContextApiCalls.person(jdbc, "ann", 1L);
        CustomContextApiCalls.person(jdbc, "bob", 1L);
        CustomContextApiCalls.person(jdbc, "root", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        api = new CustomContextApiCalls(mvc);
        api.personal("ann", "MEMORY", "anns", null, "ANN-MEMORY");
        api.personal("ann", "SKILL", "anns skill", "when ann", "ANN-SKILL");
        String off = api.personal("ann", "SKILL", "anns off skill", "when off", "ANN-OFF");
        api.post("ann", "/api/custom-context/personal/" + off + "/active", Map.of("on", false));
        api.personal("bob", "MEMORY", "bobs", null, "BOB-MEMORY");
        // System Admin 은 자기 변경을 곧바로 적용한다.
        api.ok(api.post("root", "/api/custom-context/organization/changes", Map.of("action", "CREATE",
                "kind", "MEMORY", "name", "org", "body", "ORG-MEMORY", "on", true)));
        api.ok(api.post("root", "/api/custom-context/organization/changes", Map.of("action",
                "CREATE", "kind", "SKILL", "name", "org off", "description", "when", "body", "ORG-OFF")));
    }

    @Test
    void theTurnReadsTheOpenersOnItemsAndTheOrganizationsOnItems() {
        TurnCustomContext anns = contexts.forTurn("ann");

        assertThat(anns.organizationMemories()).extracting(TurnCustomContext.Item::body).containsExactly("ORG-MEMORY");
        assertThat(anns.organizationSkills()).as("an organization item made off").isEmpty();
        assertThat(anns.personMemories()).extracting(TurnCustomContext.Item::body).containsExactly("ANN-MEMORY");
        assertThat(anns.personSkills()).extracting(TurnCustomContext.Item::name).containsExactly("anns skill");
        assertThat(anns.personSkills().get(0).description()).isEqualTo("when ann");
        assertThat(contexts.forTurn("bob").personMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("BOB-MEMORY");
    }

    @Test
    void withTheSettingOffOnlyTheOrganizationsItemsLoad_andTurningItBackBringsThemBack() {
        CustomContextApiCalls.personalContext(jdbc, false);

        TurnCustomContext off = contexts.forTurn("ann");
        assertThat(off.personMemories()).isEmpty();
        assertThat(off.personSkills()).isEmpty();
        assertThat(off.organizationMemories()).hasSize(1);

        CustomContextApiCalls.personalContext(jdbc, true);
        assertThat(contexts.forTurn("ann").personMemories()).hasSize(1);
    }

    // 역할도 Universe 도 없는 사람 — 새로 가입한 계정이 이렇다.
    @Test
    void aPersonWithNoRoleAndNoUniverseCarriesTheirItemsInAnyConversation() throws Exception {
        CustomContextApiCalls.person(jdbc, "new", null);
        api.personal("new", "MEMORY", "mine", null, "NEW-MEMORY");
        api.personal("new", "SKILL", "my skill", "when new", "NEW-SKILL");

        for (Long universe : new Long[] {null, 1L}) {
            TurnCustomContext turn = contexts.forTurn("new", universe);
            assertThat(turn.personMemories()).extracting(TurnCustomContext.Item::body).containsExactly("NEW-MEMORY");
            assertThat(turn.personSkills()).extracting(TurnCustomContext.Item::body).containsExactly("NEW-SKILL");
        }
        JsonNode told = api.ok(api.get("new", "/api/custom-context"));
        assertThat(told.path("personalEnabled").asBoolean()).isTrue();
        assertThat(told.path("personalLoads").asBoolean()).isTrue();
    }

    // 닿지 않는 Universe 의 대화는 턴을 받지 않으니 실리는 것이 없다.
    @Test
    void whatThePersonIsToldLoadsFollowsTheDeploymentsSettingAndTheUniversesTheyReach() throws Exception {
        assertThat(personalLoads("?universeId=1")).isTrue();
        assertThat(personalLoads("")).isTrue();
        assertThat(personalLoads("?universeId=2")).as("a Universe ann does not reach").isFalse();

        CustomContextApiCalls.personalContext(jdbc, false);
        assertThat(personalLoads("?universeId=1")).isFalse();
        assertThat(personalLoads("")).isFalse();
    }

    private boolean personalLoads(String query) throws Exception {
        return api.ok(api.get("ann", "/api/custom-context" + query)).path("personalLoads").asBoolean();
    }

    @Test
    void noOpenerMeansNoPersonOwnedItems() {
        assertThat(contexts.forTurn(null).personMemories()).isEmpty();
        assertThat(contexts.forTurn(" ").personSkills()).isEmpty();
        assertThat(contexts.forTurn(null).organizationMemories()).hasSize(1);
    }
}
