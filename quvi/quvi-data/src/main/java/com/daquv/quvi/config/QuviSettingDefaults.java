package com.daquv.quvi.config;


/**
 * quvi 런타임({@code QuviRuntimeConfigurationProvider} 등)이 쓰는 설정 기본값.
 *
 * <p>화면이 보여 주는 기본값도 여기서 나간다({@code SettingService.productDefaults}) — 사본을
 * 두지 않는다. 상수를 더하면 그 맵에도 넣어야 화면이 빈 칸의 뜻을 안다.
 */
public final class QuviSettingDefaults {

    private QuviSettingDefaults() {}

    // 같은 tool 을 같은 인자로 불러 같은 결과를 받는 일을 막는 횟수. 루프 상한(NodeType.defaultMaxIterations)
    // 과 별도 예산이다 — 한 회차는 "분석을 위한 추가 조회"일 수도 "이미 받은 결과를 다시 받는
    // 것"일 수도 있어, 탐색을 넉넉히 주려고 루프 상한을 올리면 헛도는 회차도 그만큼 태워진다.
    // 탐색의 길이와 달리 "같은 결과를 몇 번 받으면 헛도는 것인가"는 루프마다 다르지 않아 node 종류별 값이 아니라 상수다.
    public static final int AGENT_MAX_REPEATED_FAILURES = 3;
    // 인자를 바꿔도 같은 꼴의 결과가 잇달아 나올 때 경고하는 횟수. 0=끔 — 켜는 모델만 켠다.
    public static final int AGENT_NO_PROGRESS_WARN_AFTER = 0;
    // 같은 tool 을 한 turn 에 이만큼 부를 때마다 경고하는 횟수. 0=끔.
    public static final int AGENT_SAME_TOOL_WARN_AFTER = 0;
    // 상한에 닿으면 tool 없는 마지막 답을 한 번 받는다. 기본 켬 — 일반 오류 문구로 끝나 모은 것을 버리는 편이 나은
    // 경우가 없다.
    public static final boolean AGENT_FINAL_ON_LIMIT = true;
    public static final boolean AGENT_FINAL_AFTER_DATA_RESPONSE = false;
    public static final boolean AGENT_TEXT_TOOL_CALL_GUARD = false;
    public static final boolean AGENT_LENGTH_RETRY_NUDGE = false;
    public static final boolean AGENT_TOOL_CALL_REQUIRED = false;
    public static final boolean AGENT_EXECUTE_SQL_FROM_TEXT = false;
    // SQL agent 루프 한 번이 도는 시간의 기본 상한(초). 배포 천장(SqlAgentLoopTime)이 그 위에 선다.
    public static final int SQL_AGENT_MAX_LOOP_SECONDS = 300;
    public static final int QUVI_BOT_MAX_OVERFLOW_RECOVERY = 5;
    public static final boolean CONCURRENT_TOOL_EXECUTION = false;
    /** MakeDataResponse 를 거듭 못 채울 때 모델이 행에서 직접 숫자를 옮겨 답해도 되는지 — 기본 꺼짐(숫자를 못 만들면 알린다). */
    public static final boolean DATA_RESPONSE_FALLBACK = false;
    /** 개인 컨텍스트("내 규칙") 활성 토글 — 기본 꺼짐. 켜도 node 프롬프트에 주입 자리가 있어야 실린다. */
    public static final boolean AGENT_CONTEXT_ENABLED = false;
    /** semantic schema 밖의 컬럼·테이블을 짚은 문장을 실행 전에 거부하는가 — 기본 거부. 끄면 숨긴 열의 값이 그대로 나갈 수 있다. */
    public static final boolean REJECT_OUTSIDE_SEMANTIC_SCHEMA = true;

    /**
     * node 별 루프 상한 override 와 그 node 종류의 기본 상한 중 실제 적용할 값을 고른다.
     * node 값 {@code <= 0} 은 무효로 본다(TUI 오입력 방어).
     */
    public static int effectiveMaxIterations(Integer perNode, int nodeTypeDefault) {
        return (perNode == null || perNode <= 0) ? nodeTypeDefault : perNode;
    }

    /**
     * node 별 같은 호출 반복 상한 override 와 기본값 중 실제 적용할 값을 고른다.
     * node 값 {@code <= 0} 은 무효로 본다 — {@code 0} 은 "첫 호출부터 막힘" 이라
     * self-correction 자체가 사라지고, 정상 호출까지 원인이 안 보이는 형태로 끊긴다.
     */
    public static int effectiveMaxRepeatedFailures(Integer perNode) {
        return (perNode == null || perNode <= 0) ? AGENT_MAX_REPEATED_FAILURES : perNode;
    }
}
