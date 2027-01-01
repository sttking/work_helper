package com.daquv.quvi.dto.starterquestion;

import java.util.List;

/**
 * 빈 채팅 화면이 읽는 목록 — 운영자가 고정한 문항 뒤에 이번에 뽑힌 gold 가 선다.
 *
 * <p>어느 줄이 뽑힌 것인지는 싣지 않는다 — 사용자에게 gold 는 운영의 일이다(SQ-A4).
 *
 * @param redrawable 다시 뽑으면 다른 질문이 나올 수 있는 상태. 후보가 칸 수보다 많을 때만 참이다 — 거짓인데
 *                   [다른 질문] 이 서면 눌러도 같은 줄이 다시 선다
 */
public record StarterQuestionChatDto(List<Item> questions, boolean redrawable) {

    public record Item(String question) {
    }
}
