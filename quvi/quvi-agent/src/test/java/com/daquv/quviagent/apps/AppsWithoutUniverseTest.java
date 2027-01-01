package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;

/**
 * incident — an account standing in no Universe could not save, share, star, pin or open an app ("an app is made in a Universe,
 * and this account stands in none"); an app has no Universe, so such an account does all of it like any other.
 */
@SpringBootTest
class AppsWithoutUniverseTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AppSaves saves;
    @Autowired
    private AppSharing sharing;
    @Autowired
    private AppStore store;
    @Autowired
    private AppStars stars;
    @Autowired
    private AppMarks marks;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_app_star");
        jdbc.update("DELETE FROM quring_app_mark");
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('app_bundle', 'app_folders')");
        jdbc.update("DELETE FROM quring_app_bundle");
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bo");
    }

    @Test
    void anAccountWithNoUniverseSavesSharesStarsPinsAndOpensItsOwnApp() {
        AppSaves.Saved saved = saves.commit(saves.plan("ada", new AppSaves.Request("notes", "Notes", null, null, null, null),
                Map.of("index.html", "<p>notes</p>".getBytes(StandardCharsets.UTF_8))));
        assertThat(saved.created()).isTrue();
        assertThat(store.liveApp("notes").orElseThrow().ownerUserId()).isEqualTo("ada");

        AppSharing.Shared shared = sharing.share("ada", "notes", "USERS", List.of("bo"), null);
        assertThat(shared.now().app().visibility()).isEqualTo(AppVisibility.USERS);
        assertThat(shared.code()).as("the record tells the range before and after, and no name").isEqualTo("share:PERSONAL:USERS.1");
        assertThat(store.visibleTo(new PersonKey("bo")).stream().map(AppStore.View::id)).contains("notes");

        PersonKey ada = new PersonKey("ada");
        stars.star(ada, "notes");
        marks.pin(ada, "notes");
        marks.opened(ada, "notes");
        assertThat(stars.of(ada)).contains("notes");
        assertThat(marks.of(ada)).singleElement().satisfies(m -> {
            assertThat(m.isPinned()).isTrue();
            assertThat(m.getLastOpenedAt()).isNotNull();
        });
        assertThat(sharing.copy("bo", "notes").ownerUserId()).isEqualTo("bo");
    }
}
