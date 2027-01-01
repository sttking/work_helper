package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.i18n.Said;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 카드가 보일 것 — 무엇을, 칸마다 지금 값과 누르면 될 값, 그리고 누르면 무엇이 일어나는지.
 *
 * @param target   바뀌는 항목을 사람이 알아보는 이름(Trigger 이름, 받는 곳 이름 등)
 * @param changes  칸마다의 바뀜. 비밀 칸은 싣지 않는다 — 그 칸은 카드의 비밀값 블록이 보인다
 * @param lead     누르면 무엇을 하는지 한 문장. null 이면 {@code lead.<영역>.<op>} 이다
 * @param effect   누른 뒤 무엇이 따라오는지. 없으면 null
 * @param warning  카드가 사람에게 보이는 경고 — 그 화면이 저장 전에 묻는 확인의 말. 없으면 null
 * @param issues   누르면 저장이 발급할 비밀의 이름. 있으면 {@link SettingArea#apply} 는 그 원문을 {@link SettingApplied} 로 따로
 *                 돌려준다 — 원문을 보일 카드가 없는 길(MCP)에서는 카드를 세우지 않는다
 * @param carry    카드가 들고 가 [적용] 의 {@link SettingEdit#CARD} 칸으로 돌려줄 값 — [적용] 은 대화 밖에서 돌아 대화의 것(작업 공간 등)을
 *                 모른다. agent 는 이 칸을 쓰지 못한다
 * @param forAgent agent 만 읽는 영어 — 다음에 무엇을 읽고 부를지. 사람이 알아야 할 것을 여기만 두지 않는다. 없으면 null
 */
public record SettingPlan(Said target, List<ConfirmRequiredData.Change> changes, Said lead, Said effect, Said warning,
                          List<String> issues, Map<String, Object> carry, String forAgent) {

    public SettingPlan {
        Objects.requireNonNull(target, "a card names what it changes");
    }

    /** @param target 고객이 지은 이름이거나 {@link Said} */
    public static SettingPlan of(Object target, List<ConfirmRequiredData.Change> changes) {
        return new SettingPlan(target instanceof Said said ? said : Said.data(target), changes, null, null, null,
                List.of(), Map.of(), null);
    }

    public SettingPlan lead(Said sentence) {
        return new SettingPlan(target, changes, sentence, effect, warning, issues, carry, forAgent);
    }

    public SettingPlan effect(Said sentences) {
        return new SettingPlan(target, changes, lead, sentences, warning, issues, carry, forAgent);
    }

    public SettingPlan warning(Said sentences) {
        return new SettingPlan(target, changes, lead, effect, sentences, issues, carry, forAgent);
    }

    public SettingPlan issues(List<String> secrets) {
        return new SettingPlan(target, changes, lead, effect, warning, secrets, carry, forAgent);
    }

    public SettingPlan withCarry(Map<String, Object> values) {
        return new SettingPlan(target, changes, lead, effect, warning, issues, Map.copyOf(values), forAgent);
    }

    public SettingPlan forAgent(String english) {
        return new SettingPlan(target, changes, lead, effect, warning, issues, carry, english);
    }
}
