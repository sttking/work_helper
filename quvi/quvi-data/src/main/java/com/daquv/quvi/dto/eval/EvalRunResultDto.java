package com.daquv.quvi.dto.eval;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Bucket;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Run 상세 안의 개별 결과(한 테스트). 긴 텍스트와 tool 호출 분포가 포함된다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalRunResultDto {
    // origin 값 — JSON 으로 화면에 그대로 나간다.
    public static final String ORIGIN_CURRENT = "current";
    public static final String ORIGIN_BASELINE = "baseline";

    private Long id;
    private Long runId;
    private Integer evalCaseId;
    // NL2SQL workflow 핸들 — getWorkflowTrace 드릴다운 / 페이지 trace 링크용.
    private String workflowId;
    /** 이 결과가 쓴 Eval Profile 이름(없으면 실행한 사람의 Request Attribute). */
    private String evalProfile;
    private String inputQuestion;
    /** 밖의 agent 가 밝힌 token 수. 밝히지 않았거나 서버가 돌린 run 이면 null — 그때는 칸이 서지 않는다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long inputTokens;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long outputTokens;

    // 결과 출처(display 전용, 비영속): ORIGIN_CURRENT=조회한 versionId 에서 실행, ORIGIN_BASELINE=그 version 엔
    // 없어 source(base) version 결과로 채움. baseline fallback 은 표시 전용 carve-out.
    private String origin;
    // 표시 전용(비영속): baseline 결과를 낸 run 의 Branch 이름 — 화면 배지가 "main 에서" 로 출처를 말한다.
    private String originBranch;
    // 표시 전용(비영속): 이 결과를 낸 run 의 시작 시각 — "이전 실행" 배지가 어느 run 인지 말한다.
    private LocalDateTime runStartedAt;

    // 3축 + overall
    private Boolean resultPassed;
    private String resultFailReason;
    // Result 축의 판정(Verdict) — 이력에서도 접히지 않는다. 이 값이 생기기 전에 저장된 run 은 null.
    private Verdict resultVerdict;
    private String verdictDetail;
    /**
     * 대체 gold 로 통과했으면 그 1-based 번호와 이유 — 그때 {@link #recordedGold(int) recordedGold(0)} 은 그 대체 gold 다.
     * 대체 gold 는 turn-0 에만 걸린다. 주 gold 로 판정됐거나 이 값이 생기기 전에 저장된 결과는 null.
     */
    private Integer matchedGoldVariant;
    private String matchedGoldReason;
    // 비교 전 정규화 기록 — "무엇을 거쳐 비교했나". 정규화가 없었거나 이 기록 이전 run 이면 null.
    private List<String> normalizations;
    // 비교한 열(gold↔pred 이름 쌍) — 열 대조까지 가지 않았거나 이 기록 이전 run 이면 null.
    private List<ComparedColumn> comparedColumns;
    private Boolean timePassed;
    private String timeFailReason;
    private Boolean trajectoryPassed;
    private String trajectoryFailReason;
    private Boolean overallPassed;

    // 메트릭
    private Long nl2sqlTimeMs;
    private Long sqlExecTimeMs;
    private Long totalTimeMs;
    private Integer totalToolCalls;

    private String errorMessage;

    // text_store에서 복원된 긴 텍스트
    // 멀티턴 결과면 goldSql·goldRewrites 는 마지막 턴 것이다 — 케이스의 gold(turn-0)와 견줄 때는 recordedGold(0) 을 쓴다.
    private String goldSql;
    /** 실행 시점에 기록된 gold 치환 내역 — goldSql(치환 전)과 predSql(실행문)을 잇는 유일한 단서. */
    private List<ExecutionRewrite> goldRewrites;
    /** gold 의 실행문 — 날짜 토큰·Code Mapping 을 마친 권한 셰이핑 전 본문. null: 조각으로 나뉘어 돈 gold 이거나 옛 run. */
    private String goldUnshapedSql;
    private String predSql;
    private List<ExecutionRewrite> predRewrites;
    /** pred 의 실행문 — SL 전개·Code Mapping 을 마친 권한 셰이핑 전 본문. null: 실행되지 않았거나 옛 run. */
    private String predUnshapedSql;
    private String resultFailReasonText;
    private String timeFailReasonText;
    private String trajectoryFailReasonText;
    private String finalAnswer;
    // 결과 캐리어 (header + positional row-array). durable store(text_store,
    // EVAL_RUN_RESULT)에서 복원한 전체 결과 — detail 뷰 소스. FULL load 시에만 채워진다.
    private SqlResult goldResult;
    private SqlResult predResult;

    // 목록(latest-results) 경로에서 채우는 잘린 미리보기(상위 5 + 하위 5 + totalRows). full 배열을
    // 통짜로 싣지 않아 응답 payload 를 상수 상한으로 묶는다. 개수는 preview.totalRows 단일 소스.
    private ResultPreview goldResultPreview;
    private ResultPreview predResultPreview;

    // tool 이름 → call count
    @Builder.Default
    private Map<String, Integer> toolCallCounts = Collections.emptyMap();

    /**
     * 실행된 Trajectory(순서 있는 호출 열). load 깊이에 따라 담는 것이 다르다 — NONE 은 아예 안 싣고,
     * PREVIEW 는 도구 이름·좌표만, FULL(단건 상세)만 인자까지. 목록 payload 는 결과 개수 × 결과당
     * 배열로 곱해지므로 인자를 거기 실으면 프록시 버퍼 초과가 재현된다.
     */
    @Builder.Default
    private List<ToolCallStepRecord> toolCallSteps = Collections.emptyList();

    // 멀티턴 케이스의 턴별 요약. 단일 턴이면 null. text_store(EVAL_RUN_RESULT,
    // field_name="turnResults") JSON 에서 FULL load 시 복원.
    private List<TurnOutcome> turnResults;

    /** 화면이 배지·거르기에 그대로 그린다 — 통을 다시 가르지 않는다. 읽기 전용이라 역직렬화는 무시한다. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public Bucket getBucket() {
        return Bucket.of(overallPassed, resultVerdict, timePassed, trajectoryPassed);
    }

    /** 턴 {@code turn} 의 판정에 쓰인 gold. 그 턴이 없으면(단일 턴 결과의 k>0, 범위 밖, 기록 없는 턴) null. */
    public RecordedGold recordedGold(int turn) {
        if (turnResults == null || turnResults.isEmpty()) {
            return turn == 0 ? new RecordedGold(goldSql, goldRewrites) : null;
        }
        if (turn < 0 || turn >= turnResults.size()) return null;
        TurnOutcome t = turnResults.get(turn);
        return t == null ? null : new RecordedGold(t.getGoldSql(), t.getGoldRewrites());
    }

    public record RecordedGold(String sql, List<ExecutionRewrite> rewrites) {}
}
