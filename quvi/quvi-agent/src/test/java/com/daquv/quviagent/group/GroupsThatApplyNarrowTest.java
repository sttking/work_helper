package com.daquv.quviagent.group;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.permission.TestPermissions;

/**
 * invariant — a turn is narrowed by the Groups that apply to it, those linked to the conversation's Universe or to
 * none, and by no other: tools turned off are every one any of them turns off, models are only those every Group that
 * names a list allows, and tools that ask first are every one any of them names. An MCP Server a Group keeps to its
 * members is left out for everyone else, whatever Universe the conversation stands in, and a server no Group names is
 * met by all.
 *
 * Rule: PID-I31, PID-I43
 */
@SpringBootTest
class GroupsThatApplyNarrowTest {

    @Autowired
    private Memberships memberships;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void groups() {
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        long sales = GroupRows.group(jdbc, "Sales", 7L);
        long everywhere = GroupRows.group(jdbc, "Everywhere");
        long finance = GroupRows.group(jdbc, "Finance", 8L);
        long notMine = GroupRows.group(jdbc, "Not mine", 7L);
        for (long g : new long[] {sales, everywhere, finance}) {
            GroupRows.member(jdbc, g, "ada");
        }
        GroupRows.restrict(jdbc, sales, "TOOL_OFF", "ExecuteSql");
        GroupRows.restrict(jdbc, sales, "MODEL_ALLOWED", "m-1");
        GroupRows.restrict(jdbc, sales, "MODEL_ALLOWED", "m-2");
        GroupRows.restrict(jdbc, sales, "TOOL_ASK", "SaveResult");
        GroupRows.restrict(jdbc, everywhere, "TOOL_OFF", "SearchWeb");
        GroupRows.restrict(jdbc, everywhere, "MODEL_ALLOWED", "m-2");
        GroupRows.restrict(jdbc, everywhere, "MODEL_ALLOWED", "m-3");
        GroupRows.restrict(jdbc, finance, "TOOL_OFF", "ListTables");
        GroupRows.restrict(jdbc, finance, "MODEL_ALLOWED", "m-9");
        GroupRows.restrict(jdbc, notMine, "TOOL_OFF", "Skill");
    }

    @Test
    void theGroupsThatApplyComposeAndNoOtherDoes() {
        Memberships.Restrictions inSales = memberships.restrictions("ada", 7L);
        assertThat(inSales.toolsOff()).containsExactlyInAnyOrder("ExecuteSql", "SearchWeb");
        assertThat(inSales.models()).contains(Set.of("m-2"));
        assertThat(inSales.toolsAsk()).containsExactly("SaveResult");

        Memberships.Restrictions inNone = memberships.restrictions("ada", null);
        assertThat(inNone.toolsOff()).containsExactly("SearchWeb");
        assertThat(inNone.models()).contains(Set.of("m-2", "m-3"));
        assertThat(inNone.toolsAsk()).isEmpty();

        assertThat(memberships.restrictions("ada", 8L).models()).as("no model both lists allow").contains(Set.of());
        assertThat(memberships.restrictions("bob", 7L)).isEqualTo(Memberships.Restrictions.NONE);
        assertThat(memberships.restrictions("bob", 7L).models()).isEqualTo(Optional.empty());
    }

    @Test
    void aServerKeptToAGroupIsLeftOutForEveryoneElse() {
        long trial = GroupRows.group(jdbc, "Trial", 8L);
        long second = GroupRows.group(jdbc, "Second");
        GroupRows.member(jdbc, trial, "ada");
        GroupRows.restrict(jdbc, trial, "SERVER_ONLY", "other-quring");
        GroupRows.restrict(jdbc, second, "SERVER_ONLY", "other-quring");
        GroupRows.restrict(jdbc, second, "SERVER_ONLY", "third");

        assertThat(memberships.restrictions("ada", 7L).serversOff()).as("one Group that opens it is enough")
                .containsExactly("third");
        assertThat(memberships.restrictions("ada", null).serversOff()).containsExactly("third");
        assertThat(memberships.restrictions("bob", null).serversOff()).as("a person in no Group")
                .containsExactlyInAnyOrder("other-quring", "third");
    }

    /** Rule: PID-I43 */
    @Test
    void aFeatureOneGroupTurnsOffIsOffForItsMembersInEveryUniverseAndForNobodyElse() {
        long guests = GroupRows.group(jdbc, "Guests", 8L);
        GroupRows.member(jdbc, guests, "ada");
        GroupRows.restrict(jdbc, guests, "FEATURE_OFF", "MESSAGES");
        GroupRows.restrict(jdbc, guests, "FEATURE_OFF", "MARKET");
        GroupRows.restrict(jdbc, guests, "FEATURE_OFF", "LATER_FEATURE");

        assertThat(memberships.featuresOff("ada")).containsExactlyInAnyOrder(GroupFeature.MESSAGES, GroupFeature.MARKET);
        assertThat(memberships.featuresOff("bob")).isEmpty();
        assertThat(memberships.withFeatureOff(GroupFeature.MESSAGES, List.of("ada", "bob"))).containsExactly("ada");
        assertThat(memberships.withFeatureOff(GroupFeature.ANNOUNCEMENTS, List.of("ada", "bob"))).isEmpty();
        for (Long universe : new Long[] {7L, 8L, null}) {
            assertThat(memberships.restrictions("ada", universe).toolsOff()).as("Universe " + universe)
                    .contains("SendRoomMessage", "EditRoom", "ReadMarket", "EditMarket");
        }
        assertThat(memberships.restrictions("ada", 7L).serversOff()).as("no server is closed by it").isEmpty();
        assertThat(memberships.restrictions("bob", 7L)).isEqualTo(Memberships.Restrictions.NONE);

        jdbc.update("UPDATE quring_group SET deleted_at = CURRENT_TIMESTAMP WHERE group_id = ?", guests);
        assertThat(memberships.featuresOff("ada")).as("a deleted Group turns nothing off").isEmpty();
    }

    /** Rule: PID-I31 — a closed server is closed to the apps of only those whose Group says so. */
    @Test
    void aServerKeptToAGroupIsClosedToAppsOnlyWhereAGroupTurnsThemOff() {
        long trial = GroupRows.group(jdbc, "Trial", 8L);
        long guests = GroupRows.group(jdbc, "Guests");
        GroupRows.restrict(jdbc, trial, "SERVER_ONLY", "other-quring");
        GroupRows.restrict(jdbc, trial, "SERVER_ONLY", "third");
        GroupRows.restrict(jdbc, guests, "SERVER_ONLY", "third");
        GroupRows.restrict(jdbc, guests, "FEATURE_OFF", "CLOSED_SERVERS_IN_APPS");
        GroupRows.member(jdbc, guests, "ada");

        assertThat(memberships.serversOffInApps("ada")).containsExactly("other-quring");
        assertThat(memberships.serversOffInApps("bob")).as("closed to bob's turns, not to bob's apps").isEmpty();
        assertThat(memberships.restrictions("bob", null).serversOff()).containsExactlyInAnyOrder("other-quring", "third");
    }

    /** Rule: DL-I23 — a newer version's restriction closes what it names for everyone and leaves the others as they are. */
    @Test
    void aRestrictionOfANewerVersionClosesWhatItNames() {
        long trial = GroupRows.group(jdbc, "Trial", 8L);
        GroupRows.member(jdbc, trial, "ada");
        GroupRows.restrict(jdbc, trial, "LATER_KIND", "other-quring");

        for (String person : new String[] {"ada", "bob"}) {
            Memberships.Restrictions r = memberships.restrictions(person, 7L);
            assertThat(r.serversOff()).as(person).containsExactly("other-quring");
            assertThat(r.toolsOff()).as(person).contains("other-quring");
        }
        assertThat(memberships.restrictions("ada", 7L).toolsOff()).contains("ExecuteSql", "SearchWeb");
        assertThat(memberships.restrictions("ada", 7L).models()).contains(Set.of("m-2"));
    }

    /** Rule: DL-I23 — a member of an unknown source is narrowed by the Group and given nothing by it. */
    @Test
    void aMemberOfAnUnknownSourceIsNarrowedAndGivenNothing() {
        long later = GroupRows.group(jdbc, "Later", 7L);
        GroupRows.restrict(jdbc, later, "TOOL_OFF", "SaveAsApp");
        jdbc.update("INSERT INTO quring_group_member (group_id, user_id, source_cd, added_by, added_at)"
                + " VALUES (?, 'cleo', 'LATER', 'test', CURRENT_TIMESTAMP)", later);

        assertThat(memberships.restrictions("cleo", 7L).toolsOff()).containsExactly("SaveAsApp");
        assertThat(memberships.universesOf("cleo")).isEmpty();
        assertThat(memberships.groupsOf("cleo")).isEmpty();
    }
}
