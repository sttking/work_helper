package com.daquv.quvi.chat.dto;

import java.util.List;

/**
 * @param scopeUniverseId 이 결과에 <b>실제로</b> 걸린 축. 요청이 보낸 값과 다를 수 있다 — 운영자에게
 *                        축은 검색 필터가 아니라 격리 키라서 여기서 덮인다. 화면은 이 값을 자기
 *                        필터 칸에 되비쳐야 결과와 화면이 같은 말을 한다. 모든 축이면 null.
 * @param sort            실제로 건 정렬 {@code 열,방향}. 정렬을 고르지 않는 목록(신고자 본인 경로)이면 null.
 */
public record ChatVocPageDto(List<ChatVocDto> content, long total, Long scopeUniverseId, String sort) {

    public ChatVocPageDto(List<ChatVocDto> content, long total, Long scopeUniverseId) {
        this(content, total, scopeUniverseId, null);
    }
}
