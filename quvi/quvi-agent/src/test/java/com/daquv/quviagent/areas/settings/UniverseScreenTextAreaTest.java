package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.ScreenTextApi;
import com.daquv.quviagent.screentext.ScreenTexts;

/**
 * boundary — setting a Universe's chat words by conversation shows only the spots and languages that change, writes nothing
 * while it is a plan, and writes through the same service as the Settings screen when the person presses the card.
 *
 * Rule: CW-I22
 */
class UniverseScreenTextAreaTest {

    private ScreenTexts texts;
    private UniverseScreenTextArea area;

    @BeforeEach
    void setUp() {
        texts = mock(ScreenTexts.class);
        when(texts.read("ann", 7L)).thenReturn(new ScreenTextApi.Texts(7L,
                Map.of("footnote", Map.of("en", "Check the ledger."))));
        area = new UniverseScreenTextArea(texts);
    }

    @Test
    void aPlanListsOnlyWhatChangesAndWritesNothing() {
        SettingPlan plan = area.plan("ann", new SettingEdit("set", null, Map.of("universeId", 7, "footnote.en",
                "Check the ledger.", "inputHint.ko", "질문을 입력하세요", "emptyHeading.en", "")));

        assertThat(plan.changes()).extracting("target", "to").containsExactly(tuple("inputHint.ko", "질문을 입력하세요"));
        verify(texts, never()).write(any(), any(), any());
    }

    @Test
    void applyHandsTheNamedSpotsToTheServiceAndAUniverseThatIsNotANumberIsRefused() {
        area.apply("ann", new SettingEdit("set", null, Map.of("universeId", "7", "footnote.en", "")), null);

        verify(texts).write(eq("ann"), eq(7L), eq(Map.of("footnote", Map.of("en", ""))));
        assertThatThrownBy(() -> area.plan("ann", new SettingEdit("set", null, Map.of("universeId", "seven"))))
                .isInstanceOf(SettingRefusal.class);
        assertThat(area.fields()).extracting("name").contains("universeId", "emptyHeading.ko", "inputHint.en", "footnote.ko");
        assertThat(area.ops()).containsExactly("set");
        assertThat(List.of(area.mayRead("ann"), area.mayEdit("ann"))).containsOnly(false);
    }
}
