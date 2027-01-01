package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.context.PromptResponseDto;
import com.daquv.quvi.dto.context.PromptSearchConditionDto;
import com.daquv.quvi.dto.context.ResponseFormatResponseDto;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Agent 화면의 prompt·response format 목록을 묶는 agent type 태그. 그 화면의 태그 저장과 같은 service 를 대화의 Branch
 * 위에서 부른다. 값은 이름 단위라 id 도 이름이다 — 같은 이름의 변형 전부가 함께 바뀐다.
 */
@Component
@RequiredArgsConstructor
public class AgentTagsSettingArea implements SettingArea {

    static final String PROMPT = "prompt:";
    static final String RESPONSE_FORMAT = "responseFormat:";
    // 화면의 prompt 목록과 같은 한 쪽 — 그 화면이 읽는 만큼만 읽는다.
    private static final int PROMPT_PAGE = 1000;

    private final PromptManagementService prompts;
    private final ResponseFormatManagementService responseFormats;

    @Override
    public String name() {
        return "agentTags";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.CONTEXT;
    }

    @Override
    public Set<String> formerNames() {
        return Set.of("pipelineTags");
    }

    @Override
    public String summary() {
        return "Agent type tags of prompts and response formats on this Branch — they only group the Agent "
                + "screen's prompt and response format lists; execution reads node wiring, not tags.";
    }

    @Override
    public String screen() {
        return "Agent screen's prompt and response format lists";
    }

    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    @Override
    public boolean onBranch() {
        return true;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required("agentTypes", "array")
                .oneOf(Arrays.stream(AgentType.values()).map(Enum::name).toList())
                .note("Replaces the whole tag list of every variant with this name; [] makes it universal."));
    }

    @Override
    public Object read(SettingScope scope) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> promptRows = new LinkedHashMap<>();
        for (PromptResponseDto p : promptList(scope.versionId())) {
            promptRows.putIfAbsent(PROMPT + p.getName(), p.getAgentTypes());
        }
        Map<String, Object> formatRows = new LinkedHashMap<>();
        for (ResponseFormatResponseDto r : responseFormats.getAllActiveResponseFormats(scope.versionId())) {
            formatRows.putIfAbsent(RESPONSE_FORMAT + r.getFormatName(), r.getAgentTypes());
        }
        out.put("versionId", scope.versionId());
        out.put("prompts", promptRows);
        out.put("responseFormats", formatRows);
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Target t = target(scope, edit.id());
        Set<AgentType> next = types(edit.value("agentTypes"));
        List<String> nextNames = next.stream().map(Enum::name).toList();
        List<String> now = t.current() == null ? List.of() : t.current();
        List<Change> changes = new ArrayList<>();
        if (!Set.copyOf(now).equals(Set.copyOf(nextNames))) {
            changes.add(Change.named("agentTypes", Said.of("item.agentTags.agentTypes"), shown(now), shown(nextNames)));
        }
        Said named = t.prompt() ? Said.of("value.prompt", "name", edit.id().substring(PROMPT.length()))
                : Said.of("value.responseFormat", "name", edit.id().substring(RESPONSE_FORMAT.length()));
        return SettingPlan.of(named, changes).effect(Said.of("effect.agentTags.update"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Target t = target(scope, edit.id());
        Set<AgentType> next = types(edit.value("agentTypes"));
        if (t.prompt()) {
            prompts.updateAgentTypesOnly(t.rowId(), next, scope.versionId());
            return Map.of("id", edit.id(), "agentTypes",
                    prompts.getPromptById(t.rowId(), scope.versionId()).getAgentTypes());
        }
        responseFormats.updateAgentTypesOnly(t.rowId(), next, scope.versionId());
        return Map.of("id", edit.id(), "agentTypes",
                responseFormats.getResponseFormatById(t.rowId(), scope.versionId()).getAgentTypes());
    }

    private record Target(boolean prompt, Long rowId, List<String> current) {
    }

    // 저장은 행 id 를 받아 그 이름을 찾는다 — 이름의 첫 행이면 된다.
    private Target target(SettingScope scope, String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is `" + PROMPT + "<name>` or `" + RESPONSE_FORMAT + "<formatName>` from "
                    + "ListContexts area agentTags.");
        }
        if (id.startsWith(PROMPT)) {
            String name = id.substring(PROMPT.length());
            return promptList(scope.versionId()).stream().filter(p -> name.equals(p.getName())).findFirst()
                    .map(p -> new Target(true, p.getPromptId(), p.getAgentTypes()))
                    .orElseThrow(() -> SettingRefusal.notFound("prompt", id));
        }
        if (id.startsWith(RESPONSE_FORMAT)) {
            String name = id.substring(RESPONSE_FORMAT.length());
            return responseFormats.getAllActiveResponseFormats(scope.versionId()).stream()
                    .filter(r -> name.equals(r.getFormatName())).findFirst()
                    .map(r -> new Target(false, r.getId(), r.getAgentTypes()))
                    .orElseThrow(() -> SettingRefusal.notFound("response format", id));
        }
        throw SettingRefusal.notFound("prompt or response format", id);
    }

    private List<PromptResponseDto> promptList(Long versionId) {
        return prompts.getPrompts(new PromptSearchConditionDto(), PageRequest.of(0, PROMPT_PAGE), versionId)
                .getContent();
    }

    private static Set<AgentType> types(Object value) {
        if (!(value instanceof Collection<?> list)) {
            throw SettingRefusal.missing("agentTypes is an array of " + Arrays.toString(AgentType.values())
                    + "; [] makes it universal.");
        }
        Set<AgentType> out = EnumSet.noneOf(AgentType.class);
        for (Object o : list) {
            try {
                out.add(AgentType.valueOf(String.valueOf(o)));
            } catch (IllegalArgumentException e) {
                throw SettingRefusal.invalid("No agent type `" + o + "`. Types: "
                        + Arrays.toString(AgentType.values()));
            }
        }
        return out;
    }

    private static CardValue shown(List<String> types) {
        return types.isEmpty() ? CardValue.word("value.everyAgent") : CardValue.of(types);
    }
}
