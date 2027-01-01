package com.daquv.quviagent.group;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.permission.TestPermissions;

/**
 * invariant — the first start over a quvi deployment's people makes one quring group per Universe: named as the
 * Universe, linked to it, with the accounts that chose it as direct members (so each keeps it as their default
 * Universe) and its Assignment Condition as the join condition. A second start makes none, a Universe assembled later
 * gets none by itself, and a Group made for a Universe is never made again, whatever it is named now or whether it was
 * deleted. Universes being dissolved get none.
 *
 * Rule: PID-I33, PID-A1
 */
@SpringBootTest
class FirstStartMakesAGroupPerUniverseTest {

    @Autowired
    private GroupFirstStart firstStart;
    @Autowired
    private Accounts accounts;
    @Autowired
    private Memberships memberships;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void quviDeployment() {
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        jdbc.update("DELETE FROM quring_audit_log");
        jdbc.update("DELETE FROM quvi_universe_config");
        jdbc.update("DELETE FROM quvi_universe");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = ?", GroupFirstStart.MARK);
        universe(7, "Sales", null, "{{dept}} IN ('0215','0301')");
        universe(8, "Finance", null, null);
        universe(9, "Old", "DELETING", null);
        person("ada", 7L);
        person("bob", 7L);
        person("cy", 8L);
        person("dee", null);
    }

    @Test
    void oneGroupPerUniverseWithItsPeopleItsLinkAndItsCondition() {
        assertThat(firstStart.makeOnce()).isEqualTo(2);

        List<Map<String, Object>> groups = jdbc.queryForList("SELECT group_id, group_nm, source_cd,"
                + " made_for_universe_id, join_condition FROM quring_group ORDER BY made_for_universe_id");
        assertThat(groups).extracting(g -> g.get("GROUP_NM")).containsExactly("Sales", "Finance");
        assertThat(groups).extracting(g -> g.get("SOURCE_CD")).containsOnly("QURING");
        assertThat(groups.get(0).get("JOIN_CONDITION")).isEqualTo("{{dept}} IN ('0215','0301')");
        assertThat(groups.get(1).get("JOIN_CONDITION")).isNull();
        assertThat(membersOf(groups.get(0))).containsExactly("ada", "bob");
        assertThat(membersOf(groups.get(1))).containsExactly("cy");

        assertThat(accounts.usable("ada").map(Account::universeIds).orElseThrow()).containsExactly(7L);
        assertThat(accounts.usable("ada").map(Account::universeId).orElseThrow()).isEqualTo(7L);
        assertThat(accounts.usable("cy").map(Account::universeId).orElseThrow()).isEqualTo(8L);
        assertThat(accounts.usable("dee").map(Account::universeIds).orElseThrow()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'GROUP_CHANGED'"
                + " AND reason = 'first-start'", Integer.class)).isEqualTo(2);
    }

    @Test
    void aSecondStartMakesNoneAndALaterUniverseGetsNoneByItself() {
        assertThat(firstStart.makeOnce()).isEqualTo(2);
        universe(10, "Later", null, null);

        assertThat(firstStart.makeOnce()).isZero();
        firstStart.run(null);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group", Integer.class)).isEqualTo(2);
    }

    @Test
    void aGroupMadeForAUniverseIsNeverMadeAgainRenamedOrDeleted() {
        assertThat(firstStart.makeOnce()).isEqualTo(2);
        jdbc.update("UPDATE quring_group SET group_nm = 'Revenue' WHERE made_for_universe_id = 7");
        jdbc.update("UPDATE quring_group SET deleted_at = CURRENT_TIMESTAMP WHERE made_for_universe_id = 8");
        // 표시가 사라져 첫 기동이 다시 돌아도 Universe 마다 만든 Group 을 기억한다.
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = ?", GroupFirstStart.MARK);

        assertThat(firstStart.makeOnce()).isZero();

        assertThat(jdbc.queryForList("SELECT group_nm FROM quring_group WHERE deleted_at IS NULL",
                String.class)).containsExactly("Revenue");
        assertThat(memberships.universesOf("cy")).as("the deleted Group reaches nobody").isEmpty();
    }

    private List<String> membersOf(Map<String, Object> group) {
        return jdbc.queryForList("SELECT user_id FROM quring_group_member WHERE group_id = ?"
                + " AND source_cd = 'DIRECT' ORDER BY user_id", String.class, group.get("GROUP_ID"));
    }

    private void universe(long id, String name, String status, String condition) {
        jdbc.update("INSERT INTO quvi_universe (universe_id, name, status) VALUES (?, ?, ?)", id, name, status);
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, assignment_condition) VALUES (?, ?)", id,
                condition);
    }

    private void person(String id, Long universe) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_nm, universe_id) VALUES (?, ?, ?)", id, id, universe);
    }
}
