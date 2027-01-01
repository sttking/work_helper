package com.daquv.quvi.agent.common.tool;

/**
 * main 위의 대화가 Branch 를 여는 길 — 이름은 agent 가 짓고, 어디에 남기고 누구의 포인터를 옮기는지는 대화를 연 채널이
 * 정한다. 계약: 새 Branch 의 versionId 를 돌려준다. 이름이 이미 열린 Branch 의 것이면 사람이 있는 채널은 {@code BusinessException}, 사람 없는
 * run 은 번호를 붙인 이름으로 연다 — 열린 이름은 versionId 로 다시 읽는다.
 */
@FunctionalInterface
public interface BranchOpener {

    Long open(String branchName, String description);
}
