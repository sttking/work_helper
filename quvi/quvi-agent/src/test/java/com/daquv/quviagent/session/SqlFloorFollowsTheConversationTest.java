package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.settings.ChatSurface;
import com.daquv.quviagent.settings.ChatSurfaceFloors;
import com.daquv.quviagent.store.SessionStore;

/**
 * Purpose: invariant — whether a person is shown the SQL of an answer follows the floor of the Universe the conversation
 * stands in, not the person's default Universe: one person who reaches two Universes sees the SQL in a conversation of the
 * one that opened the editor to them and not in a conversation of the other, and a conversation in no Universe follows the
 * no-Universe floor.
 *
 * Rule: CW-I13, PID-I30
 */
@SpringBootTest
class SqlFloorFollowsTheConversationTest {

    @Autowired
    private SqlFloor sqlFloor;
    @Autowired
    private ChatSurfaceFloors floors;
    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        jdbc.update("DELETE FROM quring_deployment_setting");
        TestPermissions.account(jdbc, "ada");
        GroupRows.reach(jdbc, "ada", 7);
        GroupRows.reach(jdbc, "ada", 8);
    }

    @Test
    void theSqlIsShownInTheConversationOfTheUniverseThatOpenedTheEditorAndNotInAnother() {
        floors.change("root", 8L, ChatSurface.SQL_EDITOR, "EVERYONE");
        String inSeven = conversation(7L);
        String inEight = conversation(8L);
        String inNone = conversation(null);

        assertThat(sqlFloor.admits("ada", inEight)).isTrue();
        assertThat(sqlFloor.admits("ada", inSeven)).isFalse();
        assertThat(sqlFloor.admits("ada", inNone)).as("no Universe: its own default").isFalse();

        floors.change("root", ChatSurfaceFloors.NO_UNIVERSE, ChatSurface.SQL_EDITOR, "EVERYONE");
        assertThat(sqlFloor.admits("ada", inNone)).isTrue();
        assertThat(sqlFloor.admits("nobody", inNone)).as("a person quring does not know").isFalse();
    }

    private String conversation(Long universe) {
        String id = "c-" + UUID.randomUUID();
        store.open(id, null, "nativeloop", "ada");
        store.stampUniverse(id, universe);
        return id;
    }
}
