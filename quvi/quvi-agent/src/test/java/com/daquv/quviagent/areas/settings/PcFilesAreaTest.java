package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.pccall.PcGrantCopies;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.InEnglish;

/**
 * boundary — only a System Admin and a holder of its Permission read or change what a deployment lets agents do with files on people's PCs, and the card says
 * what turning it on means before anything is written.
 *
 * Rule: PCF-C5, PCU-C1, PCU-C5, PCF-C6, PID-I40
 */
@ExtendWith(InEnglish.class)
class PcFilesAreaTest {

    private final SystemAdmins admins = mock(SystemAdmins.class);
    private final PcFileSettings settings = mock(PcFileSettings.class);
    private final PcGrantCopies grants = mock(PcGrantCopies.class);
    private final List<AuditEntry> lines = new ArrayList<>();
    private final PcFilesArea area = new PcFilesArea(admins, settings, grants, lines::add);

    private static SettingEdit edit(String op, Map<String, Object> values) {
        return new SettingEdit(op, null, values);
    }

    @Test
    void onlyThoseItsPermissionAdmitsMayReadOrChangeIt() {
        when(admins.holds("root", "quring.pc-files.configure")).thenReturn(true);

        assertThat(area.mayEdit("root")).isTrue();
        assertThat(area.mayRead("ada")).isFalse();
        assertThat(area.mayEdit("ada")).isFalse();
    }

    @Test
    void turningItOnSaysWhatThatMeansAndWritesOnlyWhenApplied() {
        PcFileSettings.Policy off = new PcFileSettings.Policy(false, false, null, List.of());
        when(settings.get()).thenReturn(off);
        when(grants.limit(anyString(), any())).thenReturn(off);
        SettingEdit on = edit("set", Map.of("enabled", true, "maxFileMb", 20));

        SettingPlan plan = area.plan("root", on);

        assertThat(plan.changes()).hasSize(2);
        assertThat(plan.effect()).contains("the model that answers");
        assertThat(plan.warning()).contains("web search");
        verify(grants, never()).limit(any(), any());
        assertThat(lines).isEmpty();

        area.apply("root", on, null);
        verify(grants).limit("root", new PcFileSettings.Patch(true, null, 20L * 1024 * 1024));
        assertThat(plan.effect()).contains("that person grants");
        assertThat(lines).singleElement().satisfies(l -> {
            assertThat(l.actor()).isEqualTo("root");
            assertThat(l.tool() + " " + l.code()).isEqualTo("setting:pc-files enabled:true.maxFileMb:20");
        });
    }

    @Test
    void eachThingOfThePcWithAToolHasASwitchThatStartsOn() {
        PcFileSettings.Policy now = new PcFileSettings.Policy(false, false, null, List.of());
        when(settings.get()).thenReturn(now);
        when(grants.limit(anyString(), any())).thenReturn(now);

        assertThat(area.fields()).extracting(f -> f.name()).contains("camera", "screen", "mouse", "keyboard", "shell").doesNotContain("microphone", "speaker");
        assertThat(area.plan("root", edit("set", Map.of("camera", true))).changes()).as("the first value already").isEmpty();
        assertThat(area.plan("root", edit("set", Map.of("camera", false))).changes()).hasSize(1);

        area.apply("root", edit("set", Map.of("camera", false)), null);
        verify(grants).limit("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(PcThing.CAMERA, false)));
    }

    @Test
    void whichCommandsAreAskedAboutIsSetApartFromWhetherTheyRun() {
        PcFileSettings.Policy now = new PcFileSettings.Policy(false, false, null, List.of());
        when(settings.get()).thenReturn(now);
        when(grants.limit(anyString(), any())).thenReturn(now);

        assertThat(area.plan("root", edit("set", Map.of("shellAsk", "risky", "shellAskHeld", false))).changes()).as("the first values already").isEmpty();
        assertThat(area.plan("root", edit("set", Map.of("shellAsk", "never"))).effect()).contains("without a question");
        assertThatThrownBy(() -> area.plan("root", edit("set", Map.of("shellAsk", "sometimes")))).hasMessageContaining("risky, never, always");

        area.apply("root", edit("set", Map.of("shellAsk", "always", "shellAskHeld", true)), null);
        verify(grants).limit("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(), "always", true, null, null, null));
    }

    @Test
    void commandsReachWhatPeopleBlockedOnlyWhereTheDeploymentSaysSo() {
        PcFileSettings.Policy now = new PcFileSettings.Policy(false, false, null, List.of());
        when(settings.get()).thenReturn(now);
        when(grants.limit(anyString(), any())).thenReturn(now);

        assertThat(area.plan("root", edit("set", Map.of("shellKeepsBlocked", true))).changes()).as("the first value already").isEmpty();
        assertThat(area.plan("root", edit("set", Map.of("shellKeepsBlocked", false))).effect()).contains("blocked");

        area.apply("root", edit("set", Map.of("shellKeepsBlocked", false)), null);
        verify(grants).limit("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(), null, null, false, null, null));
    }

    @Test
    void theWindowsAgentsUseAndTheirClicksAreNarrowedHereAndNoWindowIsNamedInTheRecord() {
        PcFileSettings.Policy now = new PcFileSettings.Policy(false, false, null, List.of());
        when(settings.get()).thenReturn(now);
        when(settings.add(any(), any(), any())).thenReturn(now);
        when(grants.limit(anyString(), any())).thenReturn(now);

        assertThat(area.plan("root", edit("add", Map.of("allowedWindow", "excel.exe"))).effect()).contains("only this window");
        assertThat(area.plan("root", edit("set", Map.of("mouseClicks", true))).changes()).as("the first value already").isEmpty();
        assertThat(area.plan("root", edit("set", Map.of("mouseClicks", false))).changes()).hasSize(1);
        assertThat(area.plan("root", edit("set", Map.of("keepBlockedOffScreen", true))).changes()).as("on until turned off").isEmpty();
        assertThat(area.plan("root", edit("set", Map.of("keepBlockedOffScreen", false))).effect()).contains("a blocked folder");

        area.apply("root", edit("add", Map.of("blockedWindow", "Payroll")), null);
        verify(settings).add("root", PcFileSettings.Added.BLOCKED_WINDOW, "Payroll");
        assertThat(lines).singleElement().satisfies(l -> assertThat(l.code()).isEqualTo("add:blockedWindow"));
        assertThat(lines.toString()).doesNotContain("Payroll");
    }

    @Test
    void hidingTheNamesOnTheAppsWindowsIsAskedAndWrittenLikeTheOthers() {
        PcFileSettings.Policy now = new PcFileSettings.Policy(true, false, null, List.of());
        when(settings.get()).thenReturn(now);
        when(grants.limit(anyString(), any())).thenReturn(now);

        assertThat(area.plan("root", edit("set", Map.of("hideWindowNames", true))).changes()).hasSize(1);
        assertThat(area.plan("root", edit("set", Map.of("hideWindowNames", false))).changes()).as("the first value already").isEmpty();

        area.apply("root", edit("set", Map.of("hideWindowNames", true)), null);
        verify(grants).limit("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, true, Map.of()));
    }

    @Test
    void aBlockedPlaceIsRecordedWithoutItsName() {
        when(settings.add(anyString(), any(), anyString())).thenReturn(new PcFileSettings.Policy(true, false, null, List.of("D:\\private")));

        area.apply("root", edit("add", Map.of("place", "D:\\private")), null);

        assertThat(lines).singleElement().satisfies(l -> assertThat(l.code()).isEqualTo("add:place"));
        assertThat(lines.toString()).doesNotContain("private");
    }

    @Test
    void aPlaceAlreadyBlockedChangesNothingAndABadOneIsRefused() {
        when(settings.get()).thenReturn(new PcFileSettings.Policy(true, false, null, List.of("*.pst")));

        assertThat(area.plan("root", edit("add", Map.of("place", "*.pst"))).changes()).isEmpty();
        assertThat(area.plan("root", edit("delete", Map.of("place", "*.pst"))).changes()).hasSize(1);
        assertThatThrownBy(() -> area.plan("root", edit("add", Map.of("place", "a\nb")))).isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> area.plan("root", edit("set", Map.of("maxFileMb", -1)))).isInstanceOf(SettingRefusal.class);
    }

    @Test
    void theCardSaysWhichGrantsPeopleMadeEndAndWhatIsNoLongerAsked() {
        when(settings.get()).thenReturn(new PcFileSettings.Policy(true, false, null, List.of()));

        assertThat(area.plan("root", edit("set", Map.of("standingAllowed", false))).effect()).contains("Every standing grant people made ends");
        assertThat(area.plan("root", edit("set", Map.of("standingDays", 30))).effect()).contains("older than 30 days end");
        assertThat(area.plan("root", edit("set", Map.of("enabled", false))).effect()).contains("Every grant people made for files ends");
        assertThat(area.plan("root", edit("set", Map.of("readingOnly", true))).effect()).contains("for changing files ends");
        assertThat(area.plan("root", edit("set", Map.of("camera", false))).effect()).contains("the camera of the PC ends");
        assertThat(area.plan("root", edit("set", Map.of("unreadable", "run"))).effect()).contains("without a question");
        assertThat(area.plan("root", edit("set", Map.of("grantScope", "conversation", "unreadable", "ask"))).changes())
                .as("the first values already").isEmpty();
        assertThatThrownBy(() -> area.plan("root", edit("set", Map.of("grantScope", "forever")))).isInstanceOf(SettingRefusal.class);
    }

    @Test
    void aWordALabelAndAFormAreEachAddedToTheirOwnListOneAtATime() {
        PcFileSettings.Policy now = new PcFileSettings.Policy(true, false, null, List.of());
        when(settings.get()).thenReturn(now);
        when(settings.add(any(), any(), any())).thenReturn(now);

        area.apply("root", edit("add", Map.of("form", "###-##-#####")), null);
        verify(settings).add("root", PcFileSettings.Added.FORM, "###-##-#####");

        assertThatThrownBy(() -> area.plan("root", edit("add", Map.of("word", "a", "label", "b")))).isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> area.plan("root", edit("add", Map.of()))).isInstanceOf(SettingRefusal.class);
    }
}
