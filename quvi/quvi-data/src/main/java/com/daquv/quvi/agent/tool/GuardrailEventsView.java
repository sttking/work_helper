package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.GuardrailEventsViewArgs;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.GuardrailController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;

/**
 * ReadResources area mcpGuardrailEvents view events — MCP Gateway 화면 Guardrail 탭의 Event 목록을 그 탭과 같은 컨트롤러로, 그 탭의
 * 규칙 거르기와 page 로 읽는다. 누구의 Event 가 보이는지는 service 가 보는 사람으로 가린다.
 */
public class GuardrailEventsView implements SettingAreaPart {

    static final String VIEW = "events";
    static final int DEFAULT_SIZE = 50;
    static final int MAX_SIZE = 200;
    private static final List<String> LAYERS = List.of(GuardrailScope.DEPLOYMENT, GuardrailScope.UNIVERSE);

    private final GuardrailController guardrail;

    public GuardrailEventsView(GuardrailController guardrail) {
        this.guardrail = guardrail;
    }

    @Override
    public String area() {
        return "mcpGuardrailEvents";
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(VIEW, "The Guardrail Events this person sees, newest first, as the Guardrail "
                + "tab's Events list shows them — narrowed to one rule and read page by page. For \"is this rule "
                + "noisy, and which of its catches are false positives\" and for the id of an older Event to mark. "
                + "Returns totalElements, page, size, rows (each Event with id — the id op update takes —, occurredAt, "
                + "ruleId, ruleUniverseId (null for a deployment rule), ruleUniverseName, direction, detector, action, "
                + "enforced, surface, tool, actor, preview and falsePositive) and nextPage while more remain.",
                List.of(SettingField.of("rule", "string").note("A rule row id <layer>:<ruleId> from ReadResources "
                                + "area mcpGuardrail; omit for every rule. The same rule id in the other layer is "
                                + "another rule"),
                        SettingField.of("page", "integer").note("0-based, default 0; the previous response's nextPage"),
                        SettingField.of("size", "integer").note("Default " + DEFAULT_SIZE + ", 1 to " + MAX_SIZE))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        GuardrailEventsViewArgs a = ReadToolResponse.bind(filters, GuardrailEventsViewArgs.class);
        String layer = null;
        String ruleId = null;
        String rule = a.rule() == null || a.rule().isBlank() ? null : a.rule().strip();
        if (rule != null) {
            int colon = rule.indexOf(':');
            layer = colon < 0 ? null : rule.substring(0, colon);
            ruleId = colon < 0 ? null : rule.substring(colon + 1);
            // 층 없는 규칙 id 를 받으면 배포 층으로 읽혀(service 의 기본) 다른 층의 같은 id 를 잘못 잴 수 있다.
            if (layer == null || !LAYERS.contains(layer) || ruleId.isBlank()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "rule `" + a.rule() + "` is not a rule row "
                        + "id <layer>:<ruleId> with layer one of " + LAYERS + " — read the ids from ReadResources area "
                        + "mcpGuardrail, or omit rule for every rule");
            }
        }
        int page = a.page() == null ? 0 : Math.max(0, a.page());
        int size = a.size() == null ? DEFAULT_SIZE : Math.max(1, Math.min(MAX_SIZE, a.size()));
        String l = layer;
        String r = ruleId;
        return ReadToolResponse.read(VIEW, offset, () -> {
            GuardrailService.EventPage p = dataOf(guardrail.events(l, r, page, size));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("totalElements", p.totalElements());
            out.put("page", page);
            out.put("size", size);
            out.put("rows", p.rows());
            out.put("nextPage", page + 1 < p.totalPages() ? page + 1 : null);
            return out;
        });
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
