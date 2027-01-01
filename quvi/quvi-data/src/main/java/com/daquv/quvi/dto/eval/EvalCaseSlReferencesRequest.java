package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

/**
 * eval SQL 의 reference 추출 요청. POST 로 받는다 — evalCaseIds 가 많을 때 URL
 * 길이 제약을 피하기 위함.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class EvalCaseSlReferencesRequest {
    private Long versionId;
    private List<Integer> evalCaseIds;
    /**
     * evalCaseId → 그 케이스의 pred SQL 들 (index 0 = turn-0, n = 후속 턴 n). gold 는 서버가 저장소에서
     * 읽지만 pred 는 실행 산물이라 저장 대상이 아니므로 호출자가 실어 보낸다. 없으면 gold refs 만
     * 계산한다(하위호환).
     */
    private Map<Integer, List<String>> predSqls;
    /**
     * 편집 화면에서 아직 저장하지 않은 Gold SQL 들 — 저장소에 없어 호출자가 싣는다. evalCaseId 없이 분석해
     * 응답 {@code drafts} 에 같은 순서로 담긴다. 없으면 분석하지 않는다.
     */
    private List<String> draftSqls;
}
