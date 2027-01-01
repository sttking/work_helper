package com.daquv.quvi.service;

import com.daquv.quvi.dto.setting.SettingDefaults;
import com.daquv.quvi.dto.setting.Setting;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 화면에 내보내는 기본값의 키는 전부 {@link Setting} 의 실재 필드다.
 * 키가 하나라도 어긋나면 컴파일 에러가 아니라 그 칸만 조용히 빈 채로 남는다.
 *
 * Rule: TI-I62
 */
public class SettingProductDefaultsTest {

    @Test
    public void everyDefaultKey_isASettingField() {
        SettingDefaults defaults = SettingService.productDefaults();
        List<String> keys = new ArrayList<>(defaults.values().keySet());
        keys.addAll(defaults.noLimitWhenBlank());

        List<String> unknown = keys.stream().filter(k -> !hasField(k)).toList();

        assertThat(unknown).isEmpty();
        assertThat(keys).doesNotHaveDuplicates();
    }

    @Test
    public void codeLabelEquivalent_hasAProductDefaultOff_soTheScreenDrawsASwitchNotAThreeStateSelect() {
        assertThat(SettingService.productDefaults().values())
                .containsEntry("evalGlobalCodeLabelEquivalent", false);
    }

    @Test
    public void noLimitKeys_carryNoValue() {
        SettingDefaults defaults = SettingService.productDefaults();
        assertThat(defaults.values().keySet()).doesNotContainAnyElementsOf(defaults.noLimitWhenBlank());
    }

    private static boolean hasField(String name) {
        for (Field f : Setting.class.getDeclaredFields()) {
            if (f.getName().equals(name)) return true;
        }
        return false;
    }
}
