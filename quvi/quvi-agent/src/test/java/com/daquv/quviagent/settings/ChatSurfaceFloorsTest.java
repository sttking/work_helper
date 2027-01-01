package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;

/**
 * Purpose: invariant — a chat-screen spot's floor is the Universe's: the same person's conversations in different Universes
 * show different spots, a Universe the operator left alone shows the screen as it was before (SQL spots and result export from
 * Universe Admin up, image attachment to everyone), a spot that stands on another stays shut while its parent is shut, and an
 * image-attachment value the deployment held before Universes had their own still answers where the Universe set none.
 *
 * Rule: CW-I13, CW-I20
 */
@SpringBootTest
class ChatSurfaceFloorsTest {

    @Autowired
    private ChatSurfaceFloors floors;
    @Autowired
    private Accounts accounts;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        jdbc.update("DELETE FROM quring_deployment_setting");
        TestPermissions.account(jdbc, "plain");
        TestPermissions.role(jdbc, "uadmin", "UNIVERSE_ADMIN");
        for (String person : new String[] {"plain", "uadmin"}) {
            GroupRows.reach(jdbc, person, 7);
            GroupRows.reach(jdbc, person, 8);
        }
    }

    @Test
    void aUniverseNobodySetStandsAtTheScreenAsItWasBefore() {
        Map<ChatSurface, Boolean> plain = floors.admits(account("plain"));
        Map<ChatSurface, Boolean> uadmin = floors.admits(account("uadmin"));

        assertThat(plain).containsEntry(ChatSurface.SQL_EDITOR, false).containsEntry(ChatSurface.SQL_STEPS, false)
                .containsEntry(ChatSurface.RESULT_EXPORT, false).containsEntry(ChatSurface.IMAGE_ATTACHMENT, true);
        assertThat(uadmin).containsEntry(ChatSurface.SQL_EDITOR, true).containsEntry(ChatSurface.SQL_STEPS, true)
                .containsEntry(ChatSurface.RESULT_EXPORT, true).containsEntry(ChatSurface.IMAGE_ATTACHMENT, true);
    }

    @Test
    void theSamePersonSeesASpotInTheUniverseOfOneConversationAndNotInAnothers() {
        floors.change("root", 7L, ChatSurface.SQL_EDITOR, "EVERYONE");
        floors.change("root", 8L, ChatSurface.RESULT_EXPORT, "SYSTEM_ADMIN");

        assertThat(floors.admits(account("plain"), 7L, ChatSurface.SQL_EDITOR)).as("opened in Universe 7").isTrue();
        assertThat(floors.admits(account("plain"), 8L, ChatSurface.SQL_EDITOR)).as("untouched in Universe 8").isFalse();
        assertThat(floors.admits(account("uadmin"), 8L, ChatSurface.RESULT_EXPORT)).as("a Universe Admin below the floor").isFalse();
        assertThat(floors.admits(account("uadmin"), 7L, ChatSurface.RESULT_EXPORT)).as("default in Universe 7").isTrue();
    }

    @Test
    void aSpotThatStandsOnAnotherStaysShutWhileItsParentIsShut() {
        floors.change("root", 7L, ChatSurface.SQL_STEPS, "EVERYONE");
        floors.change("root", 7L, ChatSurface.SQL_EDITOR, "SYSTEM_ADMIN");

        assertThat(floors.admits(account("uadmin"), 7L).get(ChatSurface.SQL_STEPS))
                .as("steps are open to everyone but the editor is not open to this person").isFalse();

        floors.change("root", 7L, ChatSurface.SQL_EDITOR, "EVERYONE");
        assertThat(floors.admits(account("plain"), 7L).get(ChatSurface.SQL_STEPS)).isTrue();
    }

    @Test
    void anImageValueTheDeploymentHeldAnswersWhereTheUniverseSetNone() {
        jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                + " VALUES ('chatUi.imageAttachment', 'SYSTEM_ADMIN', 'root', CURRENT_TIMESTAMP)");

        assertThat(floors.floor(7L, ChatSurface.IMAGE_ATTACHMENT)).isEqualTo(ChatUiFloor.SYSTEM_ADMIN);
        assertThat(floors.floor(7L, ChatSurface.SQL_EDITOR)).as("only the image spot had a deployment value")
                .isEqualTo(ChatUiFloor.UNIVERSE_ADMIN);

        floors.change("root", 7L, ChatSurface.IMAGE_ATTACHMENT, "EVERYONE");
        assertThat(floors.floor(7L, ChatSurface.IMAGE_ATTACHMENT)).as("the Universe's own value wins")
                .isEqualTo(ChatUiFloor.EVERYONE);
        assertThat(floors.floor(8L, ChatSurface.IMAGE_ATTACHMENT)).isEqualTo(ChatUiFloor.SYSTEM_ADMIN);
    }

    @Test
    void aConversationInNoUniverseStandsAtTheNoUniverseFloors() {
        Account loner = new Account("loner", "loner", java.util.Set.of(), java.util.List.of(), null);
        assertThat(floors.admits(loner, null, ChatSurface.IMAGE_ATTACHMENT)).isTrue();

        floors.change("root", ChatSurfaceFloors.NO_UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "NONE");

        assertThat(floors.admits(loner, null, ChatSurface.IMAGE_ATTACHMENT)).as("a person with no default Universe").isFalse();
        assertThat(floors.admits(account("plain"), ChatSurfaceFloors.NO_UNIVERSE, ChatSurface.IMAGE_ATTACHMENT))
                .as("a conversation in no Universe").isFalse();
        assertThat(floors.admits(account("plain"), 7L, ChatSurface.IMAGE_ATTACHMENT)).isTrue();
    }

    private Account account(String id) {
        return accounts.usable(id).orElseThrow();
    }
}
