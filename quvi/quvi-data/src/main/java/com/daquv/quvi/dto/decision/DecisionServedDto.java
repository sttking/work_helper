package com.daquv.quvi.dto.decision;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 한 Decision Head 의 운영 정확도 — 사람이 답을 고른 예제 가운데 head 가 운영 중 고른 선택지가 답과 같은 수.
 *
 * @param weeks     turn 시각의 주(월요일)마다, 오래된 주부터
 * @param byPick    head 가 고른 선택지의 뜻마다
 * @param questions 후보를 한 prompt 로 판정하는 node 에서만 — 셀 turn 이 없으면 null
 */
public record DecisionServedDto(int count, int agreed, List<Week> weeks, Map<String, Tally> byPick, Questions questions) {

    public record Week(LocalDate week, int count, int agreed) {
    }

    public record Tally(int count, int agreed) {
    }

    /** 후보가 모두 답해진 turn 의 수와, 그 가운데 head 가 필요한 후보를 모두 고른 수. */
    public record Questions(int count, int covered) {
    }
}
