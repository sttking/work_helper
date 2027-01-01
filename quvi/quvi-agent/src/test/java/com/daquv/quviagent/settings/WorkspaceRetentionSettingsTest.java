package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * invariant — how long a conversation's files are kept is the value a System Admin saved if there is one, else the
 * deployment's value, else 90 days; a saved 0 keeps them forever, and a saved row that cannot be read never turns into a
 * period of its own.
 *
 * Rule: CFL-I6
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
class WorkspaceRetentionSettingsTest {

    @Autowired
    private WorkspaceRetentionSettings unset;
    @Autowired
    private DeploymentSettingRepository rows;
    @Autowired
    private JdbcTemplate jdbc;

    private WorkspaceRetentionSettings settings;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = ?", WorkspaceRetentionSettings.KEY);
        settings = new WorkspaceRetentionSettings(rows, 45);
    }

    @Test
    void aDeploymentThatSetNothingKeepsFilesNinetyDays() {
        assertThat(unset.current()).isEqualTo(new WorkspaceRetentionSettings.Current(90, 90, false));
    }

    @Test
    void theDeploymentValueStandsUntilASavedValueTakesOverAndClearingGivesItBack() {
        assertThat(settings.current()).isEqualTo(new WorkspaceRetentionSettings.Current(45, 45, false));

        assertThat(settings.change("root", 7)).isEqualTo(new WorkspaceRetentionSettings.Current(7, 45, true));
        assertThat(unset.days()).as("another instance reads the same saved value").isEqualTo(7);

        assertThat(settings.change("root", 0).days()).as("an explicit 0 beats the environment").isZero();

        assertThat(settings.change("root", null)).isEqualTo(new WorkspaceRetentionSettings.Current(45, 45, false));
    }

    @Test
    void aValueOutsideTheRangeIsRefusedAndChangesNothing() {
        settings.change("root", 7);

        assertThatThrownBy(() -> settings.change("root", -1)).isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> settings.change("root", ConversationRetentionSettings.MAX_DAYS + 1))
                .isInstanceOf(SettingRejectedException.class);

        assertThat(settings.days()).isEqualTo(7);
    }

    @Test
    void aSavedRowThatCannotBeReadFallsBackToTheDeploymentValue() {
        jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                + " VALUES (?, 'soon', 'root', CURRENT_TIMESTAMP)", WorkspaceRetentionSettings.KEY);

        assertThat(settings.current()).isEqualTo(new WorkspaceRetentionSettings.Current(45, 45, false));
    }
}
