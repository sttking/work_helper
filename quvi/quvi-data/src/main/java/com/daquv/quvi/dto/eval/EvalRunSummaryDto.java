package com.daquv.quvi.dto.eval;

import java.time.LocalDateTime;
import java.util.Map;

import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Run history 리스트의 한 행. 결과 데이터는 포함하지 않는다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalRunSummaryDto {
    private Long id;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private String triggeredBy;
    private Long universeId;
    private Long versionId;
    /**
     * 계약: {@code EvalRunService.fillBranchInfo} 를 태운 응답에만 branchName/versionNumber 가 채워진다 —
     * 안 태우면 둘 다 null 이고, 태운 뒤의 null 은 "versionId 는 있는데 그 version row 가 없다"(merge 후
     * Branch 삭제 등) 를 뜻한다. versionId 가 null 인 run 은 main 매핑이라 branchName 만 "main" 이고
     * versionNumber 는 null 이다 — 어느 main commit 인지는 그 run 이 남긴 적 없다.
     */
    private String branchName;
    /** Branch 안에서의 순번({@code LayerVersion.version}) — main 은 commit 마다 올라간다. */
    private Integer versionNumber;
    private String label;
    private Integer totalCount;
    private Integer passCount;
    /** 실패 = overall false 중 Grain·Range·Undecidable를 뺀 것. 다섯을 둘로 접지 않는다. */
    private Integer failCount;
    private Integer grainMismatchCount;
    private Integer rangeWiderCount;
    private Integer undecidableCount;
    private EvalRunStatus status;
    /** 이 run 이 돈 단계 — 단계 없이 돌았으면 null. {@code settingsSnapshot} 에는 없다(run 행의 칸이다). */
    private String effortPreset;

    /**
     * 이 run 이 시작될 때의 설정 스냅샷 — 전역 eval 값과 실행 방식(mode).
     * 단건 조회에만 실린다(목록은 run 당 text_store 읽기가 붙어 N+1 이 된다). 스냅샷이 없는
     * 예전 run 은 null.
     */
    private Map<String, Object> settingsSnapshot;

    // ── 아래 아홉은 run 목록 page 조회에만 채워진다. 다른 응답에서는 null 이다. ──
    private String llmModelName;
    private String evalSettingsDigest;
    /** {@link EvalRunConditionDto#getMode()} 그대로 — 스냅샷이 없는 run 은 null. */
    private String mode;
    /** 밖의 agent 가 돈 run 의 client. 서버가 돈 run 은 null. */
    private EvalRunConditionDto.Client client;
    /** run 이 돈 설정 복사본 version — 같은 Branch 의 run 이라도 사이에 Branch 를 고쳤으면 다르다. 가리킴이 없는 run 은 null. */
    private Long settingsVersionId;
    /** run 이 돈 Eval Case 묶음(case_key 집합)을 가르는 값 — 같으면 같은 Eval Case 들을 돌았다. 결과가 없으면 null. */
    private String caseSetDigest;
    private Long baseRunId;
    /** {@code baseRunId} 가 null 이면 둘 다 null 이다 — 0 이 아니다. */
    private Integer worseCount;
    private Integer betterCount;

    public static EvalRunSummaryDto from(EvalRun e) {
        return EvalRunSummaryDto.builder()
                .id(e.getId())
                .startedAt(e.getStartedAt())
                .finishedAt(e.getFinishedAt())
                .triggeredBy(e.getTriggeredBy())
                .universeId(e.getUniverseId())
                .versionId(e.getVersionId())
                .label(e.getLabel())
                .totalCount(e.getTotalCount())
                .passCount(e.getPassCount())
                .failCount(e.getFailCount())
                .status(e.getStatus())
                .effortPreset(e.getEffortPreset())
                .build();
    }
}
