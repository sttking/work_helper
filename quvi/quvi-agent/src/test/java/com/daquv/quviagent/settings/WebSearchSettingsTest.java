package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.runtime.tool.websearch.WebSearchChoice;

/**
 * invariant — the web search choice is read from the deployment's rows on every call, so another instance's change shows
 * at once; nothing chosen is off; a change touches only what it names; and a blank clears a field while a blank backend
 * is a chosen off.
 *
 * Rule: WS-I2, WS-I4
 */
@SpringBootTest
class WebSearchSettingsTest {

    @Autowired
    private WebSearchSettings settings;
    @Autowired
    private DeploymentSettingRepository repository;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_deployment_setting");
    }

    @Test
    void untilSomeoneChoosesWebSearchIsOff() {
        assertThat(settings.get()).isEqualTo(WebSearchChoice.OFF);
    }

    @Test
    void aChangeNamesOnlyWhatItChangesAndKeepsTheRest() {
        settings.change("root", new WebSearchSettings.Patch("openai", "m1", null));
        settings.change("root", new WebSearchSettings.Patch(null, "m2", null));

        assertThat(settings.get()).as("the backend the change did not name is kept, not lost")
                .isEqualTo(new WebSearchChoice("openai", "m2", null));
    }

    @Test
    void aBlankClearsAFieldAndABlankBackendIsAChosenOff() {
        settings.change("root", new WebSearchSettings.Patch("mcp", "m", "search"));
        settings.change("root", new WebSearchSettings.Patch(null, "", null));
        assertThat(settings.get()).isEqualTo(new WebSearchChoice("mcp", null, "search"));

        settings.change("root", new WebSearchSettings.Patch("", null, null));
        assertThat(settings.get()).isEqualTo(WebSearchChoice.OFF);
        assertThat(jdbc.queryForObject("SELECT setting_value FROM quring_deployment_setting"
                + " WHERE setting_key = 'webSearch.backend'", String.class)).isEqualTo("off");
    }

    @Test
    void anotherInstanceSeesTheChangeOnItsNextRead() {
        WebSearchSettings other = new WebSearchSettings(repository);

        settings.change("root", new WebSearchSettings.Patch("gemini", null, null));

        assertThat(other.get().backend()).isEqualTo("gemini");
    }

    @Test
    void aBackendThisBuildDoesNotKnowOrALongNameIsRefusedAndChangesNothing() {
        assertThatThrownBy(() -> settings.change("root", new WebSearchSettings.Patch("bing", null, null)))
                .isInstanceOf(WebSearchSettings.Rejected.class);
        assertThatThrownBy(() -> settings.change("root", new WebSearchSettings.Patch(null, "m".repeat(256), null)))
                .isInstanceOf(WebSearchSettings.Rejected.class);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_deployment_setting", Integer.class)).isZero();
    }
}
