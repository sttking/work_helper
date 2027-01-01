package com.daquv.quvi.dto.sl;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 권한 셰이핑 미리보기 요청 — 후보 규칙 + 셰이핑 대상 SQL.
 *
 * <p>{@code sqls} 가 비어 있으면 서버가 그 테이블을 참조하는 저장된 gold SQL 을 골라 셰이핑한다.
 * 값이 있으면 gold 조회를 건너뛰고 그것만 셰이핑한다 — gold 에 없는 모양(CTE·anti-join·윈도우)을
 * 확인하기 위한 자리다.
 *
 * <p>{@code evalProfile} 이 있으면 그 Eval Profile 의 Request Attribute 로 판정한다 — 테이블 거부와 조건 있는 열 제한이
 * 그 사람 기준으로 걸린다. 없으면 Request Attribute 없이 판정한다.
 *
 * <p>미리보기는 SQL 을 <b>실행하지 않고 저장하지도 않는다</b>(문자열 in / 문자열 out). 그래서
 * "행을 돌려주는 실행 경로는 전부 셰이핑을 거친다"는 규칙의 대상이 아니다.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SlAccessRulePreviewDto {

    private List<SlAccessRuleDto.Rule> rules;
    private List<String> sqls;
    private String evalProfile;
}
