// web_quvi eval/eval/eval-result-map.js 의 사본 — 저장된 결과(EvalRunResultDto)를 결과 그리기(eval-result-renderer.js)의
// store 모양으로 옮기는 순수 매핑. DOM 도 전역도 읽지 않는다.

export function mapLatestDto(dto) {
    // 목록(진입) 경로는 쿼리 결과를 아예 싣지 않는다(preview 도 null) — 결과표·개수는 펼침(또는 Eval Case 페이지)에서
    // ensureResultDetail 이 /results/{id} 로 받아 채운다. preview 가 실려오면(도구/옛 version) 그대로 사용.
    const goldPrev = dto.goldResultPreview || null;
    const predPrev = dto.predResultPreview || null;
    return {
        resultId: dto.id,   // 상세 fetch 키
        origin: dto.origin, // "baseline" = 이 version 이 아니라 base version 결과 — 행에 표시한다
        originBranch: dto.originBranch,
        runId: dto.runId,
        runStartedAt: dto.runStartedAt,
        workflowId: dto.workflowId,
        evalProfile: dto.evalProfile,
        isPass: dto.overallPassed,
        // 통은 quvi-data 가 가른 값(bucket) 그대로 — 배지·거르기가 이걸 그린다.
        bucket: dto.bucket,
        resultVerdict: dto.resultVerdict,
        verdictDetail: dto.verdictDetail,
        matchedGoldVariant: dto.matchedGoldVariant,
        matchedGoldReason: dto.matchedGoldReason,
        resultPassed: dto.resultPassed,
        timePassed: dto.timePassed,
        trajectoryPassed: dto.trajectoryPassed,
        // 실행 직후 응답과 같은 이름 — 결과 칸이 Time·Trajectory 축 사유를 결과 비교 이유와 따로 읽는다.
        timeFailReason: dto.timeFailReasonText,
        trajectoryFailReason: dto.trajectoryFailReasonText,
        predSql: dto.predSql,
        goldSql: dto.goldSql,
        goldRewrites: dto.goldRewrites,
        predRewrites: dto.predRewrites,
        goldUnshapedSql: dto.goldUnshapedSql,
        predUnshapedSql: dto.predUnshapedSql,
        nl2sqlTimeMs: dto.nl2sqlTimeMs,
        error: dto.errorMessage,
        goldResultPreview: goldPrev,
        predResultPreview: predPrev,
        finalAnswer: dto.finalAnswer,
        turnResults: dto.turnResults,
        toolCallSteps: dto.toolCallSteps,

        evalResult: {
            goldRowCount: goldPrev ? goldPrev.totalRows : 0,
            predRowCount: predPrev ? predPrev.totalRows : 0,
            reason: dto.resultFailReasonText || null,
            verdict: dto.resultVerdict,
            verdictDetail: dto.verdictDetail,
            normalizations: dto.normalizations,
            columnMatches: null,  // persist 안 됨 (live-only) — 저장되는 것은 이름 쌍뿐이다
            comparedColumns: dto.comparedColumns
        }
    };
}

// SQL 결과 캐리어({columns:[{name,type,...}], rows:[[...]]}) → preview 객체.
// ⚠️ totalRows 는 sr.rows 의 길이가 아니다 — 그 배열은 서버 detail-max-rows 에서 이미 잘려 있다.
export function sqlResultToPreview(sr, totalRows) {
    if (!sr || !Array.isArray(sr.rows) || !Array.isArray(sr.columns)) return null;
    return {
        totalRows: (totalRows != null) ? totalRows : sr.rows.length,
        columns: sr.columns.map(c => (c && typeof c === 'object') ? c.name : c),
        head: sr.rows,
        tail: []
    };
}

