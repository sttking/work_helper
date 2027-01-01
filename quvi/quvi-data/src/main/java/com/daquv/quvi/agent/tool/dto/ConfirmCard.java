package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.tool.ToolState;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 확인 카드의 [적용] 이 누른 사람으로 다시 실행할 호출 — 확인을 요구하는 도구의 첫 응답에 실린다.
 *
 * @param arguments 그 호출의 인자 그대로 — confirm 은 싣지 않는다. 적용 경로가 붙인다
 */
public record ConfirmCard(String tool, Long versionId, Map<String, Object> arguments) {

    /**
     * @return 카드를 그릴 화면이 없으면(사람 없이 연 turn) null — 그런 turn 에서도 기다리는 카드를 세우는 도구(Pipeline)는 싣는다.
     *         그 카드는 대화 기록에 남아 나중에 대화를 연 사람이 누른다
     */
    public static ConfirmCard of(ToolState state, String toolName, Object args) {
        if (!state.hasScreenForCards() && !SettingBundle.cardsWaitForAPerson(toolName)) return null;
        Map<String, Object> arguments = new LinkedHashMap<>();
        Map<String, Object> given = JsonMappers.DEFAULT.convertValue(args, new TypeReference<Map<String, Object>>() {});
        given.forEach((k, v) -> {
            if (v != null && !"confirm".equals(k)) arguments.put(k, v);
        });
        String tool = ToolName.of(toolName).map(ToolName::wire).orElse(toolName);
        return new ConfirmCard(tool, state.getVersionId(), arguments);
    }
}
