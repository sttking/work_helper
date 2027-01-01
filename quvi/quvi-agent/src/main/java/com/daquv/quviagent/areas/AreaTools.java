package com.daquv.quviagent.areas;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.usage.report.ReadUsageTool;
import com.daquv.quviagent.usage.report.UsageReport;

/**
 * 화면의 설정·운영 영역이 대화에 서는 도구 전부 — 기능마다 읽기 하나와 확인 카드 쓰기 하나다. 도구는 그 기능에서 이 사람이 읽거나 쓸 수 있는
 * 영역이 하나라도 있을 때만 선다. 영역마다의 판정은 부를 때마다 다시 한다. 화면의 도구가 이미 있는 기능(Memory·Skill)은 새 도구를 세우지 않고
 * 그 도구에 영역을 얹는다({@link #mountRead}·{@link #mountEdit}). 사용량을 읽는 {@link ReadUsageTool} 만은 영역이 아니다 — 기간을 받고
 * 앱도 부른다.
 */
@Component
public class AreaTools {

    /** 새로 서는 도구 이름 전부 — 같은 이름의 MCP 도구를 가리는 데 쓴다. */
    public static final Set<String> NAMES = Stream.concat(Stream.of(ReadUsageTool.NAME),
            Stream.of(SettingBundle.values()).filter(b -> !b.hosted()).flatMap(b -> Stream.of(b.readTool(), b.editTool())))
            .collect(Collectors.toUnmodifiableSet());

    private final SettingAreas areas;
    private final UsageReport usage;

    public AreaTools(SettingAreas areas, UsageReport usage) {
        this.areas = areas;
        this.usage = usage;
    }

    /** 새 도구를 세울 기능 가운데 이 사람이 읽거나 쓸 영역이 있는 것. */
    public List<SettingBundle> offered(String person) {
        return Stream.of(SettingBundle.values()).filter(b -> !b.hosted()).filter(b -> areas.offers(b, person)).toList();
    }

    /** 화면의 도구에 영역을 얹을지 — 이 사람이 읽거나 쓸 영역이 있는가. */
    public boolean offersOn(SettingBundle hosted, String person) {
        return hosted.hosted() && areas.offers(hosted, person);
    }

    public List<ToolDefinition> definitions(String person) {
        List<ToolDefinition> defs = new ArrayList<>();
        for (SettingBundle bundle : offered(person)) {
            defs.add(GetAreasTool.definition(bundle, areas));
            defs.add(EditAreasTool.definition(bundle, areas));
        }
        if (usage.mayRead(person)) {
            defs.add(ReadUsageTool.definition());
        }
        return defs;
    }

    public List<ToolHandler> handlers(String person, ToolGate gate) {
        return handlers(person, gate, null);
    }

    /** @param files 이 턴의 대화에 올라온 파일 — 작업 공간이 없는 턴이면 null */
    public List<ToolHandler> handlers(String person, ToolGate gate, AreaFiles files) {
        List<ToolHandler> handlers = new ArrayList<>();
        for (SettingBundle bundle : offered(person)) {
            handlers.add(new GetAreasTool(bundle, areas, person));
            handlers.add(new EditAreasTool(bundle, areas, person, gate, files));
        }
        if (usage.mayRead(person)) {
            handlers.add(new ReadUsageTool(usage, person));
        }
        return handlers;
    }

    /** 화면의 읽기 도구에 {@code area}·{@code id} 를 얹은 정의 — 본래 인자는 그대로고 {@code required} 는 영역을 부르면 쓰이지 않아 푼다. */
    public ToolDefinition mountRead(ToolDefinition host, SettingBundle bundle) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("area", AreaDefinitions.areaProperty(bundle, areas, "A setting area of this screen, read as the "
                + "screen shows it (rows carry the `id` " + bundle.editTool() + " takes); leave it out for this tool's "
                + "own work"));
        properties.put("id", Map.of("type", "string", "description", "With area: a row `id` from a read of that area, to "
                + "read it in full"));
        return mounted(host, properties, " With area it reads one of the screen's other areas instead — "
                + String.join(", ", AreaDefinitions.names(bundle, areas)) + "; without area it does the work above.");
    }

    /** 화면의 쓰기 도구에 영역의 인자를 얹은 정의. */
    public ToolDefinition mountEdit(ToolDefinition host, SettingBundle bundle) {
        Map<String, Object> properties = new LinkedHashMap<>(AreaDefinitions.editProperties(bundle, areas));
        properties.put("area", AreaDefinitions.areaProperty(bundle, areas, "A setting area of this screen, changed by a "
                + "confirmation card; leave it out for this tool's own work"));
        return mounted(host, properties, " With area it changes one of the screen's other areas instead ("
                + String.join(", ", AreaDefinitions.names(bundle, areas)) + "), by a confirmation card the signed-in "
                + "person must press as in any write here: read the area with " + bundle.readTool() + " area first for "
                + "the `id` and fields, then pass op, id and values. A secret field takes exactly {\"secret\": true}; "
                + "the person types the value into the card, or {\"sealed\": \"<id>\"} for one a command on an attached server "
                + "printed encrypted, as the read of an area with a secret field explains.");
    }

    /** 화면의 읽기 도구와 영역의 읽기를 한 이름에 묶는다. */
    public ToolHandler mountRead(ToolHandler host, SettingBundle bundle, String person) {
        return new AreaMount(host, new GetAreasTool(bundle, areas, person));
    }

    public ToolHandler mountEdit(ToolHandler host, SettingBundle bundle, String person, ToolGate gate, AreaFiles files) {
        return new AreaMount(host, new EditAreasTool(bundle, areas, person, gate, files));
    }

    private static ToolDefinition mounted(ToolDefinition host, Map<String, Object> added, String sentence) {
        Map<String, Object> schema = new LinkedHashMap<>(host.getParameters());
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = new LinkedHashMap<>((Map<String, Object>) schema.get("properties"));
        properties.putAll(added);
        schema.put("properties", properties);
        // 영역을 부르면 본래 인자가 쓰이지 않는다 — 본래 도구가 자기 인자를 스스로 검사한다.
        schema.remove("required");
        return ToolDefinition.builder().name(host.getName()).description(host.getDescription() + sentence)
                .parameters(schema).build();
    }
}
