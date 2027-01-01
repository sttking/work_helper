package com.daquv.quvi.dto.starterquestion;

import java.util.List;

/**
 * 문항으로 가져올 수 있는 gold 케이스 한 쪽.
 *
 * @param total  이 범위에서 고를 수 있는 전체 gold 수. 화면은 이것과 함께 지금 쪽을 말해야 한다 —
 *               조용히 자르면 그 목록이 전부인 줄 알고 이미 있는 gold 를 다시 만든다
 * @param offset 이 쪽이 시작하는 자리. 요청한 값이 아니라 <b>실제로 내준 자리</b>다(끝을 넘으면
 *               당겨진다) — 화면이 이 값으로 다음 자리를 계산하므로 요청값을 되울리면 넘긴 적 없는
 *               쪽으로 간다
 * @param limit  이 쪽의 크기. 화면이 정하지 않는다 — 안 보내면 여기서 정해 되돌려준다
 */
public record StarterQuestionGoldCasesDto(List<Item> cases, int total, int offset,
                                          int limit) {

    /**
     * @param lastRunPassed {@code null} 은 실패가 아니라 판정 없음이다
     * @param alreadyAdded  같은 발화의 문항이 이미 있는 상태. 고를 수는 있다 — 막는 것은 등록이다
     */
    public record Item(Integer evalCaseId, Integer displayNo, String question,
                       Boolean lastRunPassed, boolean alreadyAdded) {
    }
}
