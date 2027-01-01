package com.daquv.quviagent.runtime.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.McpSkill;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;

/**
 * 프롬프트에 이름·적용 조건만 실린 Skill 의 본문을 부르는 내장 도구. 제품 skill 의 본문은 제품이, 조직·개인 skill 의 본문은 턴 시작에
 * 읽어 둔 quring 이 들고 있고, 서버의 것은 부를 때만 서버에서 읽는다({@code resources/read}) — 이 핸들러는 게이트 말고는 서버로 가는
 * 길이 없고, 읽는 주소는 모델이 쓴 글이 아니라 서버가 알린 목록에서만 온다. 같은 이름이면 목록의 앞 것(제품 → 조직 → 개인 → 서버)이
 * 앞선다.
 */
public final class SkillTool implements ToolHandler {

    public static final String NAME = "Skill";
    private static final String ARG = "skill";
    /** 조직·개인 skill 결과의 첫 줄 머리 — quvi-data 의 {@code Skill} 결과와 같다. 대화에서 로드 증거를 읽는 열쇠라 바꾸지 않는다. */
    static final String RESULT_HEAD = "Launching skill: ";

    /** quring 이 쥔 조직·개인 skill 하나 — 본문까지. */
    public record Held(String name, String body) {
    }

    private final ToolGate gate;
    private final Map<String, Object> byName = new LinkedHashMap<>();
    private final List<String> loaded = new CopyOnWriteArrayList<>();
    private final BiConsumer<WorkflowControl, String> onHeldLoaded;

    public SkillTool(ToolGate gate, List<McpSkill> skills) {
        this(gate, List.of(), skills);
    }

    public SkillTool(ToolGate gate, List<ProductSkills.Skill> products, List<McpSkill> skills) {
        this(gate, products, List.of(), skills);
    }

    /** @param held 조직 skill 다음에 개인 skill — 목록에 선 순서다 */
    public SkillTool(ToolGate gate, List<ProductSkills.Skill> products, List<Held> held, List<McpSkill> skills) {
        this(gate, products, held, skills, (control, name) -> { });
    }

    /** @param onHeldLoaded {@code held} 의 본문을 내줄 때마다 그 턴과 이름으로 부른다 — 턴의 끝을 모르는 쪽이 쓴다 */
    public SkillTool(ToolGate gate, List<ProductSkills.Skill> products, List<Held> held, List<McpSkill> skills,
                     BiConsumer<WorkflowControl, String> onHeldLoaded) {
        this.gate = gate;
        this.onHeldLoaded = onHeldLoaded;
        products.forEach(s -> byName.putIfAbsent(s.name(), s));
        held.forEach(s -> byName.putIfAbsent(s.name(), s));
        skills.forEach(s -> byName.putIfAbsent(s.name(), s));
    }

    public static ToolDefinition definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of(ARG));
        schema.put("properties", Map.of(ARG, Map.of("type", "string",
                "description", "A name under Available skills in the system prompt, as written there")));
        return ToolDefinition.builder()
                .name(NAME)
                .description("Loads one Skill listed under Available skills in the system prompt: returns its body and "
                        + "changes nothing. Each line there is a Skill's name and the condition it applies under. When a "
                        + "condition matches the request, load that Skill before acting on the request; when none "
                        + "matches, load none. Do not load a Skill again while its body is still earlier in the "
                        + "conversation. If the body has dropped out of the conversation, loading it brings the body back")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (!(arguments.get(ARG) instanceof String name) || name.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'" + ARG + "' is required.");
        }
        Object skill = byName.get(name.strip());
        if (skill instanceof ProductSkills.Skill product) {
            loaded.add(product.name());
            return product.body();
        }
        if (skill instanceof Held custom) {
            // 본문은 원문 그대로 — JSON 으로 감싸면 줄바꿈·따옴표가 이스케이프돼 절차를 읽기 어렵다.
            loaded.add(custom.name());
            onHeldLoaded.accept(control, custom.name());
            return RESULT_HEAD + custom.name() + "\n\n" + custom.body().strip();
        }
        if (skill instanceof McpSkill served) {
            String body = gate.readSkill(control, served.uri());
            if (!ToolResponse.isError(body)) {
                loaded.add(served.name());
            }
            return body;
        }
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                "No skill named '" + name + "'. Available: " + String.join(", ", byName.keySet()) + ".");
    }

    /** 이 턴에 본문을 읽어 온 Skill 의 이름 — 읽은 순서이고 같은 것을 다시 읽으면 다시 나온다. */
    public List<String> loaded() {
        return List.copyOf(loaded);
    }
}
