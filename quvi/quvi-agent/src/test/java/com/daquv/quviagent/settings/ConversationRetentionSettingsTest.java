package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * invariant — the conversation retention period is the value an operator saved on the screen if there is one, else the
 * deployment's environment value, and a saved row that cannot be read never turns into a period of its own.
 *
 * Rule: TR-C5
 */
@SpringBootTest(properties = {"quvi.agent.conversation-retention.days=45"})
class ConversationRetentionSettingsTest {

    @Autowired
    private ConversationRetentionSettings settings;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = ?",
                ConversationRetentionSettings.KEY);
    }

    @Test
    void theDeploymentValueStandsUntilASavedValueTakesOverAndClearingGivesItBack() {
        assertThat(settings.current()).isEqualTo(new ConversationRetentionSettings.Current(45, 45, false));

        assertThat(settings.change("root", 7)).isEqualTo(new ConversationRetentionSettings.Current(7, 45, true));
        assertThat(settings.days()).isEqualTo(7);

        assertThat(settings.change("root", 0).days()).as("an explicit 0 beats the environment").isZero();

        assertThat(settings.change("root", null)).isEqualTo(new ConversationRetentionSettings.Current(45, 45, false));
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
                + " VALUES (?, 'soon', 'root', CURRENT_TIMESTAMP)", ConversationRetentionSettings.KEY);

        assertThat(settings.current()).isEqualTo(new ConversationRetentionSettings.Current(45, 45, false));
    }
}
