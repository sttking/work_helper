package com.daquv.quvi.i18n;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — the deployment's screen language is quvi-data's setting, and a deployment that still sets the old
 * name web_quvi read ({@code QUVI_DEFAULT_UI_LANGUAGE}) keeps its value without editing its {@code .env}. A person's
 * own choice comes before it; a value quvi-data does not know falls back to Korean instead of stopping startup.
 *
 * Rule: UX-I16
 */
class DeploymentUiLanguageTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
            .withBean(DeploymentUiLanguage.class);

    @Test
    void theOldNameStillSetsTheLanguage() {
        runner.withPropertyValues("QUVI_DEFAULT_UI_LANGUAGE=en")
                .run(ctx -> assertThat(ctx.getBean(DeploymentUiLanguage.class).get()).isEqualTo(UiLanguage.EN));
    }

    @Test
    void theNewKeyWinsOverTheOldName() {
        runner.withPropertyValues("QUVI_DEFAULT_UI_LANGUAGE=en", "quvi.ui-language=ko")
                .run(ctx -> assertThat(ctx.getBean(DeploymentUiLanguage.class).get()).isEqualTo(UiLanguage.KO));
    }

    @Test
    void unsetOrUnknownIsKorean() {
        runner.run(ctx -> assertThat(ctx.getBean(DeploymentUiLanguage.class).get()).isEqualTo(UiLanguage.KO));
        runner.withPropertyValues("quvi.ui-language=en-US")
                .run(ctx -> assertThat(ctx.getBean(DeploymentUiLanguage.class).get()).isEqualTo(UiLanguage.KO));
    }

    @Test
    void aPersonsChoiceComesBeforeTheDeployment() {
        DeploymentUiLanguage english = new DeploymentUiLanguage("en");

        assertThat(english.appliedTo("ko")).isEqualTo(UiLanguage.KO);
        assertThat(english.appliedTo(null)).isEqualTo(UiLanguage.EN);
    }
}
