package com.daquv.quviagent.runtime.tool;

import java.util.List;

import com.daquv.quviagent.adapter.event.Entry;

/** 턴의 마지막 답 글을 사람에게 보일 글과 다음 턴이 이어받을 글로 다듬는 도구 — 도구가 턴에 남긴 것(카드)을 답에 잇는다. */
public interface AnswerShaper {

    /**
     * @param screenText  화면에 나갈 답 글
     * @param historyText 대화 기록에 남길 답 글 — 다음 턴의 모델이 사람이 본 것을 읽는다
     * @param cards       답과 함께 화면에 낼 카드 중 아직 내지 않은 것
     */
    record Shaped(String screenText, String historyText, List<Entry.DataResponse> cards) {
    }

    Shaped shape(String text);
}
