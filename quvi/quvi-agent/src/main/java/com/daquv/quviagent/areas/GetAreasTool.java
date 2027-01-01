package com.daquv.quviagent.areas;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * 묶음 하나의 읽기 도구 — {@code area} 없이 부르면 이 사람이 읽을 수 있는 영역의 목록, 있으면 그 영역의 지금 값. 읽는 것은 화면이 그
 * 사람에게 보이는 것과 같다. 읽기는 아무것도 바꾸지 않는다.
 */
public final class GetAreasTool implements ToolHandler {

    private final SettingBundle bundle;
    private final SettingAreas areas;
    private final String person;

    /** @param person 그 턴을 연 계정 — null 이면 아무것도 읽지 않는다 */
    public GetAreasTool(SettingBundle bundle, SettingAreas areas, String person) {
        this.bundle = bundle;
        this.areas = areas;
        this.person = person;
    }

    /** @param areas 이 배포의 영역 — {@code area} 인자의 enum 이 되고, 도구가 읽는 화면의 이름이 된다 */
    public static ToolDefinition definition(SettingBundle bundle, SettingAreas areas) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("area", AreaDefinitions.areaProperty(bundle, areas, "The area to read; leave it out to list "
                + "the areas this person can open"));
        properties.put("id", Map.of("type", "string", "description", "The `id` of a row the area's read returned, to read "
                + "that row in full; only for areas that say so in their list"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(bundle.readTool())
                .description("Reads " + AreaDefinitions.what(bundle) + " as the signed-in person sees it, with the same roles "
                        + "as the screen; changes nothing. Without area it lists the areas this person can open, with "
                        + "what each is for, the ops it takes and its fields; with area it returns that area's rows (each "
                        + "with the `id` " + bundle.editTool() + " takes) and whether this person may change it. An area "
                        + "their roles do not open is refused (NOT_AUTHORIZED). A secret (a key, a password, a token) is "
                        + "never returned — only whether one is stored. To change anything use " + bundle.editTool())
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return bundle.readTool().equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (person == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No person opened this turn, so nothing is read.");
        }
        String name = arguments == null ? null : text(arguments.get("area"));
        if (name == null) {
            return ToolResponse.success(Map.of("areas", listing()));
        }
        SettingArea area = areas.find(bundle, name).orElse(null);
        if (area == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No area '" + name + "'. Areas: "
                    + String.join(", ", areas.in(bundle).stream().map(SettingArea::name).toList()));
        }
        if (!area.mayRead(person)) {
            SettingRefusal closed = areas.readClosed(area, person, "The " + area.screen() + " screen is not open to "
                    + "this person's roles, so it is not read.");
            return ToolResponse.error(closed.code(), closed.getMessage());
        }
        try {
            String id = text(arguments.get("id"));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("area", area.name());
            data.put("editable", area.mayEdit(person));
            data.put("ops", area.ops());
            data.put("fields", area.fields());
            if (id == null) {
                data.put("value", area.read(person));
            } else {
                data.put("id", id);
                data.put("detail", area.detail(person, id));
            }
            if (areas.sealed() != null && area.mayEdit(person) && area.fields().stream().anyMatch(SettingField::secret)) {
                data.put("secretFromAServer", AreaDefinitions.sealing(area, areas.sealed().recipient()));
            }
            data.put("standsAsOf", AreaDefinitions.standsAsOf(bundle));
            return ToolResponse.success(data);
        } catch (SettingRefusal e) {
            return ToolResponse.error(e.code(), e.getMessage());
        }
    }

    private List<Map<String, Object>> listing() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (SettingArea a : areas.in(bundle)) {
            if (!a.mayRead(person)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("area", a.name());
            row.put("summary", a.summary());
            row.put("editable", a.mayEdit(person));
            row.put("ops", a.ops());
            row.put("fields", a.fields());
            list.add(row);
        }
        return list;
    }

    private static String text(Object v) {
        return v instanceof String s && !s.isBlank() ? s.strip() : null;
    }
}
