package com.daquv.quviagent.settings;

import static com.daquv.quviagent.settings.PcFileSettings.Added.BLOCKED;
import static com.daquv.quviagent.settings.PcFileSettings.Added.FORM;
import static com.daquv.quviagent.settings.PcFileSettings.Added.LABEL;
import static com.daquv.quviagent.settings.PcFileSettings.Added.WORD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * boundary — a deployment that set nothing reads no file on anyone's PC; what it sets is kept apart, one value at a time, and a place
 * it blocks is kept as it was written, once.
 *
 * Rule: PCF-C5, PCU-C1, PCU-C5
 */
@SpringBootTest
class PcFileSettingsTest {

    @Autowired
    private PcFileSettings settings;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'pcFiles.%' OR setting_key LIKE 'pcUse.%'");
    }

    @Test
    void theFeatureIsOffUntilSomeoneTurnsItOnAndEachValueStandsAlone() {
        assertThat(settings.get().on()).isFalse();
        assertThat(settings.get().heldOnly()).isFalse();
        assertThat(settings.get().maxBytes()).isNull();

        settings.change("root", new PcFileSettings.Patch(null, true, 1024L));
        assertThat(settings.get().on()).as("nothing else turns it on").isFalse();
        settings.change("root", new PcFileSettings.Patch(true, null, null));
        PcFileSettings.Policy now = settings.get();
        assertThat(now.on()).isTrue();
        assertThat(now.heldOnly()).isTrue();
        assertThat(now.maxBytes()).isEqualTo(1024L);

        assertThat(settings.change("root", new PcFileSettings.Patch(null, null, 0L)).maxBytes()).isNull();
        assertThatThrownBy(() -> settings.change("root", new PcFileSettings.Patch(null, null, -1L)))
                .isInstanceOf(SettingRejectedException.class);
    }

    @Test
    void aBlockedPlaceIsKeptAsWrittenOnceAndTakenOffAlone() {
        settings.add("root", BLOCKED, " %USERPROFILE%\\Secrets ");
        settings.add("root", BLOCKED, "*.pst");
        settings.add("root", BLOCKED, "*.pst");
        assertThat(settings.get().blocked()).containsExactly("%USERPROFILE%\\Secrets", "*.pst");

        settings.remove("root", BLOCKED, "%USERPROFILE%\\Secrets");
        assertThat(settings.get().blocked()).containsExactly("*.pst");

        assertThatThrownBy(() -> settings.add("root", BLOCKED, "a\nb")).isInstanceOf(SettingRejectedException.class);
        for (int i = 1; i < PcFileSettings.MAX_PLACES; i++) {
            settings.add("root", BLOCKED, "D:\\" + i);
        }
        assertThatThrownBy(() -> settings.add("root", BLOCKED, "D:\\one more")).isInstanceOf(SettingRejectedException.class);
    }

    @Test
    void aGrantStartsNarrowUntilTheDeploymentSaysOtherwise() {
        assertThat(settings.get().grant()).isEqualTo(new PcFileSettings.Grant(false, true, true, null));
        assertThat(settings.get().look()).isEqualTo(new PcFileSettings.Look(List.of(), List.of(), List.of(), false));

        settings.change("root", new PcFileSettings.Patch(null, null, null, true, false, null, 30, true, null, null, Map.of()));
        assertThat(settings.get().grant()).isEqualTo(new PcFileSettings.Grant(true, false, true, 30));
        assertThat(settings.get().look().runUnreadable()).isTrue();
        assertThat(settings.get().on()).as("nothing else turns it on").isFalse();

        assertThatThrownBy(() -> settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, false, null, null, null, null, Map.of())))
                .as("it cannot start as what is not allowed").isInstanceOf(SettingRejectedException.class);
        assertThat(settings.change("root", new PcFileSettings.Patch(null, null, null, false, null, false, 0, null, null, null, Map.of())).grant())
                .isEqualTo(new PcFileSettings.Grant(false, false, false, null));
        assertThatThrownBy(() -> settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, -1, null, null, null, Map.of())))
                .isInstanceOf(SettingRejectedException.class);
    }

    @Test
    void whatElseToAskAboutIsKeptInListsOfItsOwn() {
        settings.add("root", WORD, " payroll ");
        settings.add("root", LABEL, "Top secret");
        settings.add("root", FORM, "###-##-#####");

        assertThat(settings.get().look()).isEqualTo(new PcFileSettings.Look(List.of("payroll"), List.of("Top secret"),
                List.of("###-##-#####"), false));
        assertThat(settings.get().blocked()).isEmpty();
        assertThat(settings.remove("root", WORD, "payroll").look().words()).isEmpty();
        assertThatThrownBy(() -> settings.add("root", FORM, "no digit")).isInstanceOf(SettingRejectedException.class);
    }

    @Test
    void theAgentReadsTheNamesOnTheAppsWindowsUntilTheDeploymentHidesThem() {
        assertThat(settings.get().hideWindowNames()).isFalse();

        assertThat(settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, true, Map.of())).hideWindowNames()).isTrue();
        settings.change("root", new PcFileSettings.Patch(true, null, null));
        assertThat(settings.get().hideWindowNames()).as("another change leaves it").isTrue();
        assertThat(settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, false, Map.of())).hideWindowNames()).isFalse();
    }

    @Test
    void riskyCommandsAreAskedAboutUntilTheDeploymentStartsItOtherwise() {
        assertThat(settings.get().shell()).isEqualTo(new PcFileSettings.ShellAsks("risky", false, true));

        PcFileSettings.Policy set = settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(), "always", true, null, null, null));
        assertThat(set.shell()).isEqualTo(new PcFileSettings.ShellAsks("always", true, true));
        assertThat(set.open(PcThing.SHELL)).isTrue();
        assertThatThrownBy(() -> settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(), "often", null, null, null, null)))
                .isInstanceOf(SettingRejectedException.class);
    }

    @Test
    void commandsAreKeptOutOfWhatThePersonBlockedUntilTheDeploymentSaysNo() {
        assertThat(settings.get().shell().keepsBlocked()).isTrue();

        assertThat(settings.change("root", keeps(false)).shell()).isEqualTo(new PcFileSettings.ShellAsks("risky", false, false));
        settings.change("root", new PcFileSettings.Patch(true, null, null));
        assertThat(settings.get().shell().keepsBlocked()).as("another change leaves it").isFalse();
        assertThat(settings.change("root", keeps(true)).shell().keepsBlocked()).isTrue();
    }

    private static PcFileSettings.Patch keeps(boolean blocked) {
        return new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(), null, null, blocked, null, null);
    }

    @Test
    void everythingElseOfThePcIsOpenUntilItIsClosedOneByOne() {
        assertThat(PcThing.values()).allMatch(settings.get()::open);

        PcFileSettings.Policy closed = settings.change("root",
                new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(PcThing.CAMERA, false)));
        assertThat(closed.closed()).containsExactly(PcThing.CAMERA);
        assertThat(closed.on()).as("the files' switch is another").isFalse();
        assertThat(settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null,
                Map.of(PcThing.CAMERA, true))).closed()).isEmpty();
    }
}
