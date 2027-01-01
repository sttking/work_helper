package com.daquv.quvi.agent.tool.settings;

import java.util.List;

/**
 * 저장이 비밀을 발급했을 때 {@link SettingArea#apply} 가 돌려주는 것 — 결과와 발급한 비밀을 따로 들고 나와, 비밀은 tool 결과에
 * 섞이지 않고 누른 사람의 카드로만 간다.
 *
 * @param result agent 에게 돌아갈 저장 결과. 발급한 원문을 싣지 않는다
 */
public record SettingApplied(Object result, List<IssuedSecret> issued) {
}
