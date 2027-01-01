package com.daquv.quviagent.areas;

import java.util.List;

import com.daquv.quviagent.relay.ConfirmCard;

/**
 * 쓰기 전에 사람에게 보일 것 — 무엇이 지금 값에서 새 값으로 바뀌는가. 만드는 동안에는 아무것도 쓰지 않는다.
 *
 * <p>계약: 여기 실리는 글은 모두 그 사람의 화면 언어다({@code Words}).
 *
 * @param target  카드의 첫 문장에 설 대상 이름. 없으면 null
 * @param changes 바뀌는 항목. 비밀 항목은 값 대신 표지를 싣는다
 * @param effect  이 쓰기가 일으킬 일 한 줄. 없으면 null
 * @param warning 누르기 전에 읽어야 할 한 줄. 없으면 null
 * @param issues  쓰기가 만들어 낼 값의 이름(비밀번호·코드) — 값은 카드를 누른 사람의 답으로만 간다
 * @param preview 카드에 함께 설 화면. 없으면 null
 * @param lead    누르면 되는 일 한 문장. null 이면 {@code card.lead.<영역>.<op>} 이 말한다
 */
public record SettingPlan(String target, List<ConfirmCard.Change> changes, String effect, String warning,
                          List<String> issues, CardPreview preview, String lead) {

    public SettingPlan {
        changes = changes == null ? List.of() : List.copyOf(changes);
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    public SettingPlan(String target, List<ConfirmCard.Change> changes, String effect, String warning) {
        this(target, changes, effect, warning, List.of(), null, null);
    }

    public SettingPlan issuing(String... names) {
        return new SettingPlan(target, changes, effect, warning, List.of(names), preview, lead);
    }

    public SettingPlan showing(CardPreview shown) {
        return new SettingPlan(target, changes, effect, warning, issues, shown, lead);
    }

    /** op 하나가 하는 일이 하나가 아닐 때만 — 그 밖에는 영역과 op 의 문장이 선다. */
    public SettingPlan leading(String sentence) {
        return new SettingPlan(target, changes, effect, warning, issues, preview, sentence);
    }

    public static SettingPlan of(String target, List<ConfirmCard.Change> changes) {
        return new SettingPlan(target, changes, null, null);
    }
}
