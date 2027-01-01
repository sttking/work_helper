package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.EditSettingAreasArgs;
import com.daquv.quvi.agent.tool.settings.SecretValues;
import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingRefusal;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.agent.tool.settings.SettingTests;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.exception.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * 설정 카드 op test — 설정 화면의 시험 버튼을 부르는 사람으로 곧바로 돌린다. 저장하는 것이 없어 카드도 Branch 도 없고, 바깥에
 * 무엇을 보내는 일(시험 메일, Webhook 시험 발송)은 시험이 아니라 op send 의 카드다. 값에 비밀은 받지 않는다.
 */
final class SettingEvalRun {

    private final SettingAreas areas;
    private final SettingTests screenTests;

    /** @param screenTests Settings 화면의 시험. 없는 배포면 null — 그때 {@code settings} 는 시험이 없는 영역이다 */
    SettingEvalRun(SettingAreas areas, SettingTests screenTests) {
        this.areas = areas;
        this.screenTests = screenTests;
    }

    String run(ToolState state, EditSettingAreasArgs args, Long universeId) {
        // 카드를 세우지 않으므로 누름으로 올 길이 없다 — 온다면 사람이 본 카드가 아니다.
        if (state.isConfirmCardApply()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op test runs at once and has no card to apply. "
                    + "Nothing was run.");
        }
        if (args.settings() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op test takes area, test, id and values, not "
                    + "settings. Nothing was run.");
        }
        String name = blankToNull(args.area());
        name = name == null ? SettingAreas.SETTINGS : name;
        String test = blankToNull(args.test());
        if (SettingAreas.PERMISSION_SETTINGS.containsKey(name)) {
            return ToolResponse.error(ToolResponse.NOT_PERMITTED, SettingAreas.PERMISSION_SETTINGS.get(name));
        }
        SettingTests target = SettingAreas.SETTINGS.equals(name) ? screenTests : areas.find(name).orElse(null);
        if (target == null && !SettingAreas.SETTINGS.equals(name)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, areas.unknown(name));
        }
        if (target == null || target.tests().isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, name + " has no tests. Areas with tests: "
                    + testedAreas());
        }
        if (test == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "test is required with op test — one of "
                    + name + "'s tests: " + target.tests().keySet());
        }
        Set<QuviRole> held = QuviRole.expand(AuthContext.getCurrentRoles());
        if (held.stream().noneMatch(target.testers()::contains)) {
            String who = target.testers().stream().map(QuviRole::name).sorted().collect(Collectors.joining(" or "));
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Testing " + name + " takes " + who + ", as the "
                    + target.screen() + "'s test button — nothing was run.");
        }
        if (!target.tests().containsKey(test)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, name + " has no test `" + test + "`. Tests: "
                    + target.tests().keySet());
        }
        Map<String, Object> values = args.values() == null ? Map.of() : args.values();
        String noSecret = "A test takes no secret: with id it uses that stored row's secret, and an unsaved secret is "
                + "tested by a person on the " + target.screen() + ". Nothing was run.";
        for (Map.Entry<String, Object> e : values.entrySet()) {
            if (SettingEdit.isSecretMarker(e.getValue())) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getKey() + " is marked secret. " + noSecret);
            }
            String path = SecretValues.firstSecretLooking(e.getKey(), e.getValue());
            if (path != null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, SettingAreaEdit.secretShapeRefusal(path,
                        noSecret));
            }
        }
        SettingScope scope = new SettingScope(state.getUserId(), universeId, state.getVersionId());
        Object result;
        try {
            result = target.test(scope, test, blankToNull(args.id()), values);
        } catch (SettingRefusal r) {
            return ToolResponse.error(r.code(), r.getMessage());
        } catch (BusinessException e) {
            HttpStatus status = e.getHttpStatus();
            if (status == null || status.is5xxServerError()) {
                throw e;
            }
            String code = status == HttpStatus.FORBIDDEN || status == HttpStatus.UNAUTHORIZED
                    ? ToolResponse.NOT_AUTHORIZED : ToolResponse.INVALID_ARGUMENT;
            return ToolResponse.error(code, name + ": " + e.getMessage() + " Nothing was run.");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("area", name);
        data.put("test", test);
        data.put("result", result);
        return ToolResponse.success(data);
    }

    // 이 사람이 읽는 켜진 영역 가운데 시험이 있는 것 — 거절에 맞는 값으로 싣는다.
    private List<String> testedAreas() {
        List<String> out = new ArrayList<>();
        if (screenTests != null && !screenTests.tests().isEmpty()) {
            out.add(SettingAreas.SETTINGS);
        }
        for (SettingArea a : areas.readableBy(QuviRole.expand(AuthContext.getCurrentRoles()))) {
            if (!a.tests().isEmpty()) {
                out.add(a.name());
            }
        }
        return out;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
