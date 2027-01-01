package com.daquv.quvi.service;

import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingRefusal;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.agent.tool.settings.WebLoginSettingArea;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — web UI 로그인 유휴 시간은 5~1440분, 계정당 동시 로그인 수는 1 이상만 받고, 비우기(null)는 받는다. Settings 화면의
 * 저장과 agent 의 확인 카드가 같은 범위로 거절한다.
 *
 * Rule: AR-I27
 * Rule: AR-I28
 */
class LoginSettingRangeTest {

    @ParameterizedTest
    @ValueSource(ints = {4, 1441, 0})
    void anIdleTimeOutsideTheRangeIsRefusedOnBothDoors(int minutes) {
        assertThatThrownBy(() -> SettingService.requireLoginLimits(patch(SettingService.LOGIN_IDLE_MINUTES, minutes)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> area().plan(scope(), edit(SettingService.LOGIN_IDLE_MINUTES, minutes)))
                .isInstanceOf(SettingRefusal.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 1440})
    void theRangesEndsAreAccepted(int minutes) {
        assertThatCode(() -> SettingService.requireLoginLimits(patch(SettingService.LOGIN_IDLE_MINUTES, minutes)))
                .doesNotThrowAnyException();
        assertThatCode(() -> area().plan(scope(), edit(SettingService.LOGIN_IDLE_MINUTES, minutes)))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void aLimitBelowOneIsRefusedOnBothDoors(int limit) {
        assertThatThrownBy(() -> SettingService.requireLoginLimits(patch(SettingService.LOGIN_CONCURRENT_LIMIT, limit)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> area().plan(scope(), edit(SettingService.LOGIN_CONCURRENT_LIMIT, limit)))
                .isInstanceOf(SettingRefusal.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {SettingService.LOGIN_IDLE_MINUTES, SettingService.LOGIN_CONCURRENT_LIMIT})
    void clearingIsAccepted(String key) {
        assertThatCode(() -> SettingService.requireLoginLimits(patch(key, null))).doesNotThrowAnyException();
        assertThatCode(() -> area().plan(scope(), edit(key, null))).doesNotThrowAnyException();
    }

    private static JsonNode patch(String key, Integer value) {
        Map<String, Object> body = new HashMap<>();
        body.put(key, value);
        return JsonMappers.DEFAULT.valueToTree(body);
    }

    private static SettingEdit edit(String key, Integer value) {
        Map<String, Object> values = new HashMap<>();
        values.put(key, value);
        return new SettingEdit(SettingEdit.SET, null, values);
    }

    private static WebLoginSettingArea area() {
        SettingService settings = mock(SettingService.class);
        when(settings.loadSettingForEditor(any(), any())).thenReturn(Setting.builder().build());
        return new WebLoginSettingArea(settings);
    }

    private static SettingScope scope() {
        return new SettingScope("admin1", 1L, null);
    }
}
