package com.daquv.quvi.dto.attribute;

import java.util.List;

/**
 * 속성 이름 매핑 한 벌 — IdP 가 보내는 이름을 quvi 안에서 쓸 이름에 맞춘다.
 *
 * <p><b>매핑이 없어도 대부분 맞는다.</b> 비교가 구분자와 대소문자를 무시하므로 {@code dept_cd} 는
 * 매핑 없이 {@code {{deptCd}}} 에 붙는다. 매핑이 필요한 자리는 이름이 <b>정말 다를</b> 때다 —
 * URI 모양 claim 이름이나 디렉터리 속성 코드가 그렇다.
 *
 * @param entries 순서는 화면 표시용이고 판정에 쓰이지 않는다
 */
public record AttributeMappingDto(List<Entry> entries) {

    public AttributeMappingDto {
        entries = entries != null ? List.copyOf(entries) : List.of();
    }

    /**
     * @param source IdP·호출자가 보내는 이름
     * @param name   quvi 안에서 쓸 이름. 저장 표기는 camelCase 하나이고, 정규화 후 다른 항목과 겹치면
     *               저장이 거부된다 — 런타임 우선순위를 두지 않는다
     * @param list   값이 여럿일 수 있는 속성인가. 규칙 등록 검증이 이것을 보고 {@code =} 자리에
     *               목록이 오는 것을 막는다
     */
    public record Entry(String source, String name, boolean list) {
    }
}
