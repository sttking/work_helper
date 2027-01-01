package com.daquv.quviagent.areas.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.CardLines;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.InEnglish;

/**
 * invariant — an operator who opens another person's app to everyone, or deletes it, reads the owner's account on the
 * confirmation before pressing it; on an app of their own the confirmation names no owner.
 *
 * Rule: QAP-I11
 */
@SpringBootTest
@ExtendWith(InEnglish.class)
class MyAppsAreaTest {

    private static final Map<String, Object> TO_ALL = Map.of("visibility", "ALL");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AppSaves saves;
    @Autowired
    private MyAppsArea area;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app");
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "op");
        TestPermissions.account(jdbc, "ada");
        TestPermissions.role(jdbc, "op", "SYSTEM_ADMIN");
        app("ada", "notes", "Notes");
        app("op", "board", "Board");
    }

    private void app(String owner, String id, String name) {
        saves.commit(saves.plan(owner, new AppSaves.Request(id, name, null, null, null, null),
                Map.of("index.html", "<p>hi</p>".getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void openingAnotherPersonsAppToEveryoneNamesItsOwner() {
        SettingPlan theirs = area.plan("op", new SettingEdit("update", "notes", TO_ALL));

        assertThat(theirs.target()).isEqualTo("Notes (owned by ada)");
        assertThat(CardLines.of(theirs.changes()))
                .containsExactly("Who can read it: Only its owner → Everyone on this deployment");
        assertThat(area.plan("op", new SettingEdit("update", "board", TO_ALL)).target()).isEqualTo("Board");
    }

    @Test
    void deletingAnotherPersonsAppNamesItsOwnerInsteadOfCallingItYours() {
        SettingPlan theirs = area.plan("op", new SettingEdit("delete", "notes", Map.of()));

        assertThat(theirs.target()).isEqualTo("Notes (owned by ada)");
        assertThat(CardLines.of(theirs.changes())).containsExactly("App: an app of ada → Deleted");
        assertThat(CardLines.of(area.plan("op", new SettingEdit("delete", "board", Map.of())).changes()))
                .containsExactly("App: your app → Deleted");
    }
}
