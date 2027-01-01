package com.daquv.quvi.dto.eval;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.query.SqlResult;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Builder;
import lombok.Data;

import java.util.List;

import com.daquv.quvi.dto.agent.UserQuestion;
import java.util.Map;

@Data
@Builder
public class EvalComparisonResult {
    private String errorMessage;

    /**
     * 재개가 돌기 전에 런타임이 거절했다(대기 만료·대기 중인 turn 이 아님·이미 실행 중). 이 결과는 거절 문구를 실은 Fail 일 뿐
     * 채점이 아니라서, 마감된 run 의 확정 행을 덮어쓰지 않는다. 저장되지 않는다.
     */
    @JsonIgnore
    private boolean resumeRefused;

    // SQL
    private String predSql;
    private String goldSql;

    // gold 가 실행 직전 겪은 변형(날짜 토큰·SL 전개·Code Mapping·RLS 주입). 표시 전용 — 판정 무관.
    // goldSql·predSql 은 둘 다 <b>작성 원문</b>이라, 이 목록이 없으면 읽는 쪽이 두 SQL 의 리터럴이
    // 같은 대상을 가리키는지 판정할 수 없다.
    private List<ExecutionRewrite> goldRewrites;
    /** gold 의 실행문 — 날짜 토큰·Code Mapping 을 마친 권한 셰이핑 전 본문. null: 조각으로 나뉘어 돈 gold 이거나 옛 run. */
    private String goldUnshapedSql;

    // pred(agent 원문)가 실행문이 되기까지의 변형 — gold 와 <b>같은 네 층</b>이다. 두 목록이 같은
    // 화면에서 나란히 읽히므로 층이 갈리면 사용자가 그 차이를 gold/pred 의 차이로 오독한다.
    private List<ExecutionRewrite> predRewrites;
    /** pred 의 실행문 — SL 전개·Code Mapping 을 마친 권한 셰이핑 전 본문. null: 실행되지 않았거나 옛 run. */
    private String predUnshapedSql;

    // 대체 gold 로 통과한 경우 그 변형의 1-based 인덱스 (주 gold 로 통과/실패 시 null). goldSql 은 그때
    // 매칭된 대체 gold 로 세팅된다 — UI/디버그 "대체 gold N 로 통과" 표시용. 판정 로직엔 영향 없음.
    private Integer matchedGoldVariant;
    // 그 대체 gold 가 대표하는 정의 선택 — 옛 대체 gold 는 이유가 없어 null.
    private String matchedGoldReason;

    // 비교 결과
    private SqlEvalResult evalResult;

    // 실행 결과 캐리어 (preview 생성 + durable 저장의 원천). header + positional row-array
    // eval 은 이 캐리어를 positional 로 비교하고, ResultPreview.of 가 여기서
    // 상위/하위 5행 projection 을 만든다.
    private SqlResult goldResult;
    private SqlResult predResult;

    // 응답의 text — 되묻는 글·SQL 없이 끝난 agent 의 글·오류. 채점하지 않는다.
    private String finalAnswer;

    // ReQuestion (사용자 추가 입력 대기 상태)
    private boolean pending;
    // 대기(pending)일 때만 — finalAnswer 가 푼 글의 구조(선택지). 화면이 고르게 한다.
    private List<UserQuestion> questions;

    // 메타
    private String workflowId;
    /** 이 비교가 쓴 Eval Profile 이름(없으면 실행한 사람의 Request Attribute). 값은 싣지 않는다. */
    private String evalProfile;
    /** 밖의 agent 가 밝힌 이 답의 입력·출력 token 수 — 서버가 돌린 run 은 null. */
    private Long inputTokens;
    private Long outputTokens;
    /**
     * 이 결과가 민감 컬럼에 닿았는가 — gold·pred 어느 쪽이든 닿았으면 true. 저장부가 이 결과의 답변·결과 표·
     * 턴별 결과를 <b>한 단위로</b> at-rest 암호화할지 정한다(한 화면에 나란히 뜨는 두 표 중 하나만 at-rest 암호화하면 나머지가 샌다).
     */
    private boolean sensitiveTouched;
    /** 채점 화면이 운영자에게 낼 때의 Masking 재료. null 이면 가릴 것이 없다. */
    private MaskDisplay operatorMask;
    /** 채점 화면이 일반 사용자에게 낼 때의 Masking 재료 — {@link #operatorMask} 를 포함한다. */
    private MaskDisplay userMask;
    private long executionTimeMs;
    /** {@link #executionTimeMs} 를 모른다 — 밖의 agent 가 밝히지 않았다. 참이면 저장은 시간을 비워 둔다. */
    private boolean executionTimeUnknown;

    // ── 세 축(Result/Time/Trajectory) 평가 결과 ──────────────────────────────
    // overallPassed = resultPassed && timePassed && trajectoryPassed (세 축 모두).
    private Boolean resultPassed;
    private String resultFailReason;
    // Result 축의 판정(다섯) — resultPassed 는 verdict == PASS 의 파생값이다. Undecidable·Grain·Range는 여기로만
    // 전달된다(resultPassed 로는 셋 다 false 라 구분이 사라진다). Result 축이 없는 턴/실패 경로는 null.
    private Verdict resultVerdict;
    private String verdictDetail;
    private Boolean timePassed;
    private String timeFailReason;
    private Boolean trajectoryPassed;
    private String trajectoryFailReason;
    private Boolean overallPassed;

    // ── 메트릭 ─────────────────────────────────────────────────────────
    private Long nl2sqlTimeMs;        // NL2SQL agent 호출 시간 (실패 시 측정된 만큼)
    private Long sqlExecTimeMs;       // 이번 호출에서 ExecuteSql 이 쓴 SQL 실행 시간의 합 — 실패한 시도 포함
    private Integer totalToolCalls;   // tool 호출 총 횟수
    private Map<String, Integer> toolCallCounts; // tool name → 호출 횟수
    // 실행된 Trajectory — 순서와 인자를 담는다. 턴 결과에서는 turnIndex=0 이고, 멀티턴 케이스 결과로 접힐 때
    // 그 턴의 번호로 다시 찍힌다(케이스 안에서 (turnIndex, seq) 가 호출 하나를 유일하게 가리키도록).
    private List<ToolCallStepRecord> toolCallSteps;

    // ── 멀티턴 ────────────────────────────────────────────────
    // 단일 턴 케이스는 null. 멀티턴이면 turn-0..N 각 턴의 요약(top-level 필드는 마지막 턴,
    // overallPassed 는 전 턴 AND).
    private List<TurnOutcome> turnResults;
}
