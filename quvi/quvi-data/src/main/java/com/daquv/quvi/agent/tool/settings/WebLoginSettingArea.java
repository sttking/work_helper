package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolAuditNote;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 배포의 web UI 로그인 — 쓰지 않으면 끝나는 시간과 계정당 동시 로그인 수(AR-I27, AR-I28). Settings 화면 로그인 탭과 같은 값이고, 저장은
 * 그 화면의 저장과 같은 {@link SettingService#updateSettingFields} 다. 읽기는 그 화면을 여는 사람, 고치기는 System Admin 만이다.
 */
@Component
public class WebLoginSettingArea implements SettingArea {

    public static final String NAME = "webLogin";

    private final SettingService settingService;

    public WebLoginSettingArea(SettingService settingService) {
        this.settingService = settingService;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String summary() {
        return "The deployment's web UI login: minutes without use after which a login ends, and how many logins one "
                + "account holds at once (a newer login ends the oldest). Both apply to logins opened after the save.";
    }

    @Override
    public String screen() {
        return "Settings screen (Login tab)";
    }

    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(SettingService.LOGIN_IDLE_MINUTES, "integer").note("Minutes, "
                        + SettingService.LOGIN_IDLE_MINUTES_MIN + " to " + SettingService.LOGIN_IDLE_MINUTES_MAX
                        + "; null = the deployment's default time (two hours unless its environment sets another)"),
                SettingField.of(SettingService.LOGIN_CONCURRENT_LIMIT, "integer").note("1 or more; null = no limit. "
                        + "MCP, API Keys and the UI check entry are not counted"));
    }

    @Override
    public Object read(SettingScope scope) {
        Setting now = settingService.loadSettingForEditor(scope.userId(), scope.versionId());
        Map<String, Object> value = new LinkedHashMap<>();
        value.put(SettingService.LOGIN_IDLE_MINUTES, now.getLoginIdleMinutes());
        value.put(SettingService.LOGIN_CONCURRENT_LIMIT, now.getLoginConcurrentLimit());
        return value;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Setting now = settingService.loadSettingForEditor(scope.userId(), scope.versionId());
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        if (edit.has(SettingService.LOGIN_IDLE_MINUTES)) {
            Integer next = whole(SettingService.LOGIN_IDLE_MINUTES, edit.value(SettingService.LOGIN_IDLE_MINUTES),
                    SettingService.LOGIN_IDLE_MINUTES_MIN, SettingService.LOGIN_IDLE_MINUTES_MAX);
            if (!Objects.equals(now.getLoginIdleMinutes(), next)) {
                changes.add(ConfirmRequiredData.Change.of(SettingService.LOGIN_IDLE_MINUTES,
                        idle(now.getLoginIdleMinutes()), idle(next)));
            }
        }
        if (edit.has(SettingService.LOGIN_CONCURRENT_LIMIT)) {
            Integer next = whole(SettingService.LOGIN_CONCURRENT_LIMIT,
                    edit.value(SettingService.LOGIN_CONCURRENT_LIMIT), 1, Integer.MAX_VALUE);
            if (!Objects.equals(now.getLoginConcurrentLimit(), next)) {
                changes.add(ConfirmRequiredData.Change.of(SettingService.LOGIN_CONCURRENT_LIMIT,
                        limit(now.getLoginConcurrentLimit()), limit(next)));
            }
        }
        return SettingPlan.of(Said.of("target.webLogin"), changes).effect(Said.of("effect.webLogin.set"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        ObjectNode patch = JsonMappers.DEFAULT.createObjectNode();
        for (String key : List.of(SettingService.LOGIN_IDLE_MINUTES, SettingService.LOGIN_CONCURRENT_LIMIT)) {
            if (edit.has(key)) {
                patch.set(key, JsonMappers.DEFAULT.valueToTree(edit.value(key)));
            }
        }
        // 바꾸기 전에 읽는다 — 이전 값은 카드의 인자에 없다.
        String note = settingService.loginChangeNote(patch);
        settingService.updateSettingFields(scope.userId(), patch, null);
        ToolAuditNote.add(note);
        return read(scope);
    }

    private static Integer whole(String field, Object value, int min, int max) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())
                && n.longValue() >= min && n.longValue() <= max) {
            return n.intValue();
        }
        throw SettingRefusal.invalid(field + " must be a whole number from " + min
                + (max == Integer.MAX_VALUE ? " up" : " to " + max) + ", or null, not " + value
                + ". Nothing was changed.");
    }

    private static CardValue idle(Integer minutes) {
        return minutes == null ? CardValue.word("value.deploymentDefault")
                : CardValue.word("value.minutes", "n", minutes);
    }

    private static CardValue limit(Integer limit) {
        return limit == null ? CardValue.word("value.noLimit") : CardValue.of(limit);
    }
}
