package com.daquv.quvi.dto.eval;

import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

// 같은 질문 덮어쓰기는 여기 싣지 않는다 — 이 본문은 수동 등록 경로로도 그대로 들어오므로, 운영자의 파일 반입만
// EvalCrudService#importEvalCases 의 인자로 켠다.
@Getter
@NoArgsConstructor
public class AddEvalCasesRequest {
    private Long universeId;
    private List<EvalCaseRequest> evalCases;
    /** 쓸 Branch. null 은 그 Universe 의 active main 으로 풀려 거부된다(main 은 승인된 PR 로만 바뀐다). */
    private Long versionId;

    public AddEvalCasesRequest(Long universeId, Long versionId, List<EvalCaseRequest> evalCases) {
        this.universeId = universeId;
        this.versionId = versionId;
        this.evalCases = evalCases;
    }
}
