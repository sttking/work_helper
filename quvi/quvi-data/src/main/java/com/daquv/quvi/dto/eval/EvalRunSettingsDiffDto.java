package com.daquv.quvi.dto.eval;

import com.daquv.quvi.dto.sl.SlDiffResult;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 두 run 사이에 바뀐 설정. {@code diff} 는 Branch diff 와 같은 {@link SlDiffResult} 다 — {@code fromVersionId} 의 설정에서
 * {@code toVersionId} 의 설정으로 가며, 기준(base) run 이 from, 이 run 이 to 다.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class EvalRunSettingsDiffDto {

    public enum Status {
        /** diff 가 있다(바뀐 것이 없으면 entries 가 빈다). */
        AVAILABLE,
        /** 견줄 기준이 없다 — 직전 완료 run 이 없다. */
        NO_BASE,
        /** 이 run 이 돌던 때의 설정이 남아 있지 않다(기능 이전의 run·기록 실패·꺼짐). */
        NO_RECORD_RUN,
        /** 기준 run 이 돌던 때의 설정이 남아 있지 않다. */
        NO_RECORD_BASE
    }

    private Long runId;
    /** 기준이 run 이면 그 run, version 이면 비어 있다. */
    private Long baseRunId;
    private Long baseVersionId;
    private Status status;
    private Long fromVersionId;
    private Long toVersionId;
    private SlDiffResult diff;
    /** 이 run 이 돌았던 곳. */
    private EvalRunOriginDto runOrigin;
    /** 기준이 run 이면 그 run 이 돌았던 곳, version 이면 그 version. 기준이 없으면 비어 있다. */
    private EvalRunOriginDto baseOrigin;
}
