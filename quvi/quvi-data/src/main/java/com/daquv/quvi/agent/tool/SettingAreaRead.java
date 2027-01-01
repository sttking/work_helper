package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.agent.tool.settings.SettingRefusal;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** 설정 읽기 의 영역 쪽 — 그 화면을 여는 사람에게 그 화면이 보이는 값과 기록을, 쓰는 칸의 모양과 함께. */
final class SettingAreaRead {

    private final SettingAreas areas;
    private final SettingAreaParts parts;

    SettingAreaRead(SettingAreas areas, SettingAreaParts parts) {
        this.areas = areas;
        this.parts = parts;
    }

    /** Settings 화면 값의 응답 옆에 서는 영역 목록 — 이 사람이 읽는 켜진 영역과, 읽지 않아도 view 가 열린 영역(그 view 만). */
    List<Map<String, Object>> list() {
        Set<QuviRole> held = QuviRole.expand(AuthContext.getCurrentRoles());
        List<Map<String, Object>> out = new ArrayList<>();
        for (SettingArea a : areas.enabled()) {
            boolean reads = held.stream().anyMatch(a.readers()::contains);
            List<String> views = reads ? parts.names(a, SettingAreaParts.VIEWS)
                    : parts.viewsOpenTo(a, held).stream().map(SettingAction::name).toList();
            if (!reads && views.isEmpty()) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("area", a.name());
            row.put("summary", a.summary());
            if (!views.isEmpty()) {
                row.put("views", views);
            }
            row.put("ops", parts.ops(a));
            row.put("editable", SettingAreaEdit.refusedRole(a) == null);
            if (!a.tests().isEmpty()) {
                row.put("tests", a.tests());
            }
            out.add(row);
        }
        return out;
    }

    /**
     * @param id 설정 읽기 의 {@code id} — 그 행의 상세({@link SettingArea#detail})를 읽는다. 없으면 null
     */
    String read(String name, Integer offset, String id, SettingScope scope) {
        String refused = refused(name);
        if (refused != null) {
            List<SettingAction> open = areas.find(name)
                    .map(a -> parts.viewsOpenTo(a, QuviRole.expand(AuthContext.getCurrentRoles()))).orElse(List.of());
            if (open.isEmpty() || id != null && !id.isBlank()) {
                return refused;
            }
            // 영역은 읽지 않고 그 view 만 읽는 사람 — 무엇을 어떤 거르기로 읽는지만 준다.
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("views", open);
            body.put("hidden", List.of("value", "fields", "ops"));
            return ToolResponse.success(body);
        }
        SettingArea area = areas.find(name).orElseThrow();
        String rowId = blankToNull(id);
        try {
            return ReadToolResponse.read(name, offset, () -> {
                Map<String, Object> body = new LinkedHashMap<>();
                if (rowId != null) {
                    body.put("id", rowId);
                    body.put("detail", area.detail(scope, rowId));
                    return body;
                }
                body.put("ops", parts.ops(area));
                body.put("editable", SettingAreaEdit.refusedRole(area) == null);
                body.put("fields", area.fields());
                List<SettingAction> views = parts.of(area, SettingAreaParts.VIEWS);
                if (!views.isEmpty()) {
                    body.put("views", views);
                }
                List<SettingAction> buttons = parts.of(area, SettingAreaParts.BUTTONS);
                if (!buttons.isEmpty()) {
                    body.put("buttons", buttons);
                }
                if (!area.tests().isEmpty()) {
                    body.put("tests", area.tests());
                }
                body.put("value", area.read(scope));
                return body;
            });
        } catch (SettingRefusal r) {
            return ToolResponse.error(r.code(), r.getMessage());
        }
    }

    /** 영역 화면의 기록 하나 — 영역을 읽는 사람만, 그 view 가 적은 거르기만 받는다. */
    String view(ToolState state, Long universeId, String name, String view, Map<String, Object> filters,
                Integer offset) {
        SettingArea found = areas.find(name).orElse(null);
        SettingAreaPart open = found == null ? null : parts.find(found, view, SettingAreaParts.VIEWS);
        Set<QuviRole> held = QuviRole.expand(AuthContext.getCurrentRoles());
        String refused = open != null && held.stream().anyMatch(open.viewReaders()::contains) ? null : refused(name);
        if (refused != null) {
            return refused;
        }
        SettingArea area = found;
        SettingAreaPart part = open;
        if (part == null) {
            List<String> views = parts.names(area, SettingAreaParts.VIEWS);
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, views.isEmpty()
                    ? name + " has no views; read it without view."
                    : name + " has no view `" + view + "`. Views: " + views);
        }
        SettingAction action = SettingAreaParts.action(part, view, SettingAreaParts.VIEWS);
        Map<String, Object> given = filters == null ? Map.of() : filters;
        Set<String> untaken = new TreeSet<>();
        given.forEach((k, v) -> {
            if (v != null && !action.takes(k)) {
                untaken.add(k);
            }
        });
        if (!untaken.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "view " + view + " does not take filters "
                    + untaken + "; it takes " + action.takes().stream().map(SettingField::name).toList());
        }
        try {
            return part.view(state, universeId, view, given, offset);
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        } catch (SettingRefusal r) {
            return ToolResponse.error(r.code(), r.getMessage());
        }
    }

    // 영역 읽기와 view 가 같은 문으로 거절한다 — view 는 그 영역 화면의 것이라 화면을 여는 사람만 읽는다.
    private String refused(String name) {
        if (SettingAreas.PERMISSION_SETTINGS.containsKey(name)) {
            return ToolResponse.error(ToolResponse.NOT_PERMITTED, SettingAreas.PERMISSION_SETTINGS.get(name));
        }
        SettingArea area = areas.find(name).orElse(null);
        if (area == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, areas.unknown(name));
        }
        Set<QuviRole> held = QuviRole.expand(AuthContext.getCurrentRoles());
        if (held.stream().noneMatch(area.readers()::contains)) {
            List<String> open = parts.viewsOpenTo(area, held).stream().map(SettingAction::name).toList();
            // 누가 읽는지를 함께 준다 — 없으면 답은 권한이 없다고만 하고 누구에게 부탁할지 말하지 못한다.
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, name + " is read by the people who open the "
                    + area.screen() + " (" + QuviRole.labelsOf(area.readers()) + "), as that screen refuses anyone "
                    + "else." + (open.isEmpty() ? ""
                    : " You read only its views " + open + "."));
        }
        return null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
