package com.daquv.quvi.dto.sl;

import java.util.List;

/**
 * 화면 저장이 바꾼 글의 인용 경고 하나 — 문장은 화면이 사람의 언어로 짓는다.
 *
 * @param text        UNCITED 면 원문에 쓴 이름, 아니면 인용 괄호 안
 * @param suggestions UNCITED 일 때 바꿔 쓸 인용들(컬럼 이름만 쓴 경우 그 이름을 가진 테이블마다 하나), 아니면 빈 목록
 */
public record DescriptionCitationWarning(Kind kind, String text, List<String> suggestions) {

    public enum Kind {
        UNCITED,
        BROKEN,
        /** 대상 없는 인용 가운데 Semantic Context memory 의 이름 — memory 는 인용 대상이 아니다. */
        MEMORY,
        INACTIVE
    }
}
