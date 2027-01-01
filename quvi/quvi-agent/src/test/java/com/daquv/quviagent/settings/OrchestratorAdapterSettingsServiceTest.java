package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.claude.ClaudeSettings;
import com.daquv.quviagent.adapter.codex.CodexSettings;

/**
 * invariant — the model, the effort and the two timeouts of Claude Code and Codex are the deployment's: a saved cell is what the next
 * session opens with, an empty cell is the product default, a value out of range is refused and saves nothing, and a saved row that
 * cannot be read never turns into a value of its own.
 *
 * Rule: AGH-I38
 */
@SpringBootTest
class OrchestratorAdapterSettingsServiceTest {

    @Autowired
    private DeploymentSettingRepository settings;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private OrchestratorAdapterSettingsService service;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE ?",
                OrchestratorAdapterSettingsService.KEY_PREFIX + "%");
        service = new OrchestratorAdapterSettingsService(settings, transactionManager);
    }

    @Test
    void anUntouchedDeploymentRunsOnTheProductDefaults() {
        assertThat(service.claudeSettings()).isEqualTo(ClaudeSettings.DEFAULT);
        assertThat(service.codexSettings()).isEqualTo(CodexSettings.DEFAULT);
        OrchestratorAdapterSettingsService.View view = service.view("claude");
        assertThat(view.source()).isEqualTo("default");
        assertThat(view.defaults().requestTimeoutSeconds()).isEqualTo(30);
        assertThat(view.defaults().openTimeoutSeconds()).isEqualTo(60);
    }

    @Test
    void aSavedValueIsWhatTheNextSessionOpensWithAndOnlyForThatAdapter() {
        service.save("root", "claude", new OrchestratorAdapterSettingsService.Request("sonnet", "high", 90, 120));

        ClaudeSettings claude = service.claudeSettings();
        assertThat(claude.model()).isEqualTo("sonnet");
        assertThat(claude.effort()).isEqualTo("high");
        assertThat(claude.requestTimeout()).isEqualTo(Duration.ofSeconds(90));
        assertThat(claude.openTimeout()).isEqualTo(Duration.ofSeconds(120));
        assertThat(claude.sidecarCommand()).as("the command is never a setting").isEqualTo(ClaudeSettings.DEFAULT.sidecarCommand());
        assertThat(claude.passEnv()).isEqualTo(ClaudeSettings.DEFAULT.passEnv());
        assertThat(service.codexSettings()).isEqualTo(CodexSettings.DEFAULT);
        OrchestratorAdapterSettingsService.View view = service.view("claude");
        assertThat(view.source()).isEqualTo("saved");
        assertThat(view.updatedBy()).isEqualTo("root");
    }

    @Test
    void anEmptiedCellFallsBackToTheDefaultWhileTheOthersStay() {
        service.save("root", "codex", new OrchestratorAdapterSettingsService.Request("gpt-5", "low", 45, 75));
        service.save("root", "codex", new OrchestratorAdapterSettingsService.Request("gpt-5", null, null, 75));

        CodexSettings codex = service.codexSettings();
        assertThat(codex.model()).isEqualTo("gpt-5");
        assertThat(codex.effort()).isNull();
        assertThat(codex.requestTimeout()).isEqualTo(CodexSettings.DEFAULT.requestTimeout());
        assertThat(codex.openTimeout()).isEqualTo(Duration.ofSeconds(75));
    }

    @Test
    void clearingGivesBackTheProductDefaults() {
        service.save("root", "claude", new OrchestratorAdapterSettingsService.Request("sonnet", "high", 90, 120));

        assertThat(service.clear("claude").source()).isEqualTo("default");

        assertThat(service.claudeSettings()).isEqualTo(ClaudeSettings.DEFAULT);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_deployment_setting WHERE setting_key LIKE ?",
                Integer.class, OrchestratorAdapterSettingsService.KEY_PREFIX + "claude.%")).isZero();
    }

    @Test
    void aValueOutOfRangeIsRefusedAndSavesNothing() {
        service.save("root", "claude", new OrchestratorAdapterSettingsService.Request("sonnet", "low", 30, 60));

        assertThatThrownBy(() -> service.save("root", "claude",
                new OrchestratorAdapterSettingsService.Request("opus", "max", null, null)))
                .isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save("root", "claude",
                new OrchestratorAdapterSettingsService.Request("opus", "high", 4, null)))
                .isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save("root", "claude",
                new OrchestratorAdapterSettingsService.Request("opus", "high", null, 601)))
                .isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save("root", "claude",
                new OrchestratorAdapterSettingsService.Request("m".repeat(256), "high", null, null)))
                .isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save("root", "gemini",
                new OrchestratorAdapterSettingsService.Request("opus", "high", null, null)))
                .isInstanceOf(SettingRejectedException.class);

        assertThat(service.view("claude").values())
                .isEqualTo(new OrchestratorAdapterSettingsService.Request("sonnet", "low", 30, 60));
    }

    @Test
    void aSavedRowThatCannotBeReadFallsBackToTheDefaultForThatCellOnly() {
        service.save("root", "claude", new OrchestratorAdapterSettingsService.Request("sonnet", "low", 30, 60));
        jdbc.update("UPDATE quring_deployment_setting SET setting_value = 'soon' WHERE setting_key = ?",
                OrchestratorAdapterSettingsService.KEY_PREFIX + "claude.requestTimeoutSeconds");
        jdbc.update("UPDATE quring_deployment_setting SET setting_value = 'extreme' WHERE setting_key = ?",
                OrchestratorAdapterSettingsService.KEY_PREFIX + "claude.effort");

        ClaudeSettings claude = new OrchestratorAdapterSettingsService(settings, transactionManager).claudeSettings();

        assertThat(claude.requestTimeout()).isEqualTo(ClaudeSettings.DEFAULT.requestTimeout());
        assertThat(claude.effort()).isNull();
        assertThat(claude.model()).isEqualTo("sonnet");
    }
}
