package com.daquv.quvi.service.agent;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

/**
 * node 별 override — 저장된 모델 호출 칸 위에 agent 실행 제어값이 더 붙는다. "override 가 있는가"의 답도 둘이다 —
 * {@link #hasAnyOverride()} 는 모델 호출 칸만, {@link #hasAnyNodeOverride()} 는 이 묶음 전체를 본다.
 */
// 배포된 node 행의 override 와 version 배선 snapshot 에는 걷어낸 칸이 남아 있다 — 모르는 칸에서 터지면 그 node 의 다른
// 조정까지 읽히지 않는다.
@JsonIgnoreProperties({"carryAgentAnswer", "fstringEnabled", "forceFinalAfter", "firstToolChoice", "autoCodeMapping", "deepThink"})
@Getter
@Setter
@NoArgsConstructor
public class NodeOverride {

    // 배포에 저장된 node override 의 모델 호출 칸 — 읽고 되써서 값이 사라지지 않게 두는 것이다. 이 서버는 모델을 부르지 않는다.
    private String modelName;
    private String modelType;
    private String url;
    private Double temperature;
    private Integer maxTokens;
    private Double topP;
    private Integer topK;
    private Integer thinkingBudget;
    private String verbosity;
    private String effort;
    private Boolean parallelToolCalls;


    /**
     * 이 node 의 agent 루프 상한 override. null = node 종류의 기본 상한 사용.
     * node 값 {@code <= 0} 은 무효로 본다({@code QuviSettingDefaults#effectiveMaxIterations}).
     */
    private Integer maxIterations;

    /**
     * 이 node 의 LLM 호출 재시도 횟수 — 있으면 실패 키마다의 횟수를 전부 이 값으로 대신한다. null = 배포·version 의 키별 횟수.
     * {@code 0}("이 node 에서는 다시 하지 않는다")은 유효값이라 음수만 무효로 본다
     * ({@code QuviSettingDefaults#effectiveRetryOverride} — maxIterations 와 다른 점).
     */
    private Integer retryCount;

    /**
     * 같은 tool 이 같은 오류를 연달아 이만큼 돌려주면 이 node 의 agent 루프를 멈춘다. null = 코드 기본값
     * ({@code QuviSettingDefaults#AGENT_MAX_REPEATED_FAILURES}) 사용. node 값 {@code <= 0} 은
     * 무효로 본다 — {@code 0} 은 정상 호출까지 첫 실패에서 끊어 self-correction 이 사라진다.
     * tool-calling node 가 모두 읽는다.
     */
    // node 행은 RenamedStoredKeyMigration 이 옮겼다 — 이름을 바꾸기 전에 저장된 Agent nodes Suggestion 의 override 가 옛 이름을
    // 들고 있어 읽기만 받는다. 걷으면 그 Suggestion 의 적용이 「node editor does not take」로 거절된다. 쓰기는 새 이름 하나다.
    @JsonAlias("maxSqlErrorRetries")
    private Integer maxRepeatedFailures;

    /**
     * 같은 tool 이 인자와 상관없이 같은 꼴의 결과를 잇달아 이만큼 돌려주면 그 tool 결과에 경고를 잇는다(막지는 않는다). null = 끔.
     * 2 미만은 무효다. tool-calling node 가 모두 읽는다.
     *
     * <p>노브를 둔 이유: 인자를 조금씩 바꾸며 헛도는 정도는 모델마다 갈려, 켜는 모델만 켠다.
     */
    private Integer noProgressWarnAfter;

    /**
     * 한 turn 에서 같은 tool 을 이만큼 부를 때마다 그 tool 결과에 경고를 잇는다(막지는 않는다) — 결과가 매번 달라도 센다. null = 끔.
     * 2 미만은 무효다. tool-calling node 가 모두 읽는다.
     *
     * <p>노브를 둔 이유: 답을 낼 때를 모르고 같은 tool 을 계속 부르는 정도가 모델마다 갈린다.
     */
    private Integer sameToolWarnAfter;

    /**
     * 같은 호출 반복 상한이나 반복 상한에 닿았을 때, 내부 문구로 끝내지 않고 tool 없는 마지막 답을 한 번 받는다. null = 켬
     * ({@code QuviSettingDefaults#AGENT_FINAL_ON_LIMIT}). tool-calling node 가 모두 읽는다.
     */
    private Boolean finalOnLimit;

    /** {@code MakeDataResponse} 가 성공하면 다음 LLM 호출을 tool 없이 해 답을 마무리하게 한다. null = 끔. orchestrator 만 읽는다 — sqlAgent 에는 그 tool 이 없다. */
    private Boolean finalAfterDataResponse;

    /**
     * tool 호출 없이 끝난 응답이 호출을 글로 쓴 꼴이면 사용자의 답으로 확정하지 않고 고쳐 다시 받는다. null = 끔.
     * tool-calling node 가 모두 읽는다.
     *
     * <p>노브를 둔 이유: 호출 형식을 글로 쓰는 모델과 그렇지 않은 모델이 갈린다.
     */
    private Boolean textToolCallGuard;

    /**
     * 이 node 의 모든 LLM 호출을 {@code tool_choice: required} 로 보낸다 — 모델은 글로 끝낼 수 없다. null = 끔(매 호출 auto).
     * 마지막 답 강제의 호출은 이 값과 무관하게 tool 없이 간다. tool-calling node 가 모두 읽는다.
     *
     * <p>노브를 둔 이유: tool 을 부르지 않고 글로 끝내는 모델과 그렇지 않은 모델이 갈린다.
     * <p>함정: 켜면 loop 는 끝내는 tool(ExecuteSql 성공 등)이나 상한에서의 마지막 답으로만 끝난다 — 글로 답하는 node
     * (Orchestrator·sqlAgent 의 직접 답)는 상한까지 돈다.
     */
    private Boolean toolCallRequired;

    /**
     * tool 호출 없이 끝난 응답이 SELECT 문을 글로 쓴 것이면 DirectAnswer 로 확정하지 않고, 그 문장을 모델이 부른 것처럼
     * {@code ExecuteSql} 의 같은 길(검증·권한·마스킹)로 실행한다. null = 끔. nl2sql sqlAgent 만 읽는다.
     *
     * <p>노브를 둔 이유: {@code toolCallRequired} 를 지키지 않는 서빙(gpt-oss on vLLM 등)이 있고, 호출을 다시 받는 길은 LLM 호출이
     * 한 번 더 들어 속도가 중요한 배포에서는 쓸 수 없다.
     */
    private Boolean executeSqlFromText;

    /** 길이 한도로 끊긴 응답을 다시 받을 때 같은 요청을 되풀이하지 않고 짧게 답하라는 말을 더한다. null = 끔. tool-calling node 가 모두 읽는다. */
    private Boolean lengthRetryNudge;

    /**
     * ExecuteSql 응답 한 page 의 글자 예산 — 이만큼에 드는 행을 싣고 나머지는 agent 가 이어 읽는다.
     * null/{@code <= 0} = 기본 page({@code PresentationConfig#DEFAULT_PAGE_CHARS}). nl2sql sqlAgent 만 읽는다.
     * 그 순간 대화가 쓸 수 있는 남은 입력보다 크면 남은 입력까지만 쓴다({@code PresentationConfig#forUsedChars}).
     *
     * <p>노브를 둔 이유: 한 행의 길이가 배포마다 수십 배 갈리고, 모델 입력창도 배포마다 다르다.
     */
    private Integer resultViewMaxChars;

    /**
     * SQL agent 루프 한 번이 돌 수 있는 시간(초). null = {@code QuviSettingDefaults#SQL_AGENT_MAX_LOOP_SECONDS}. 배포 천장보다 크면
     * 천장까지만 쓴다. nl2sql sqlAgent 만 읽는다.
     */
    private Integer maxLoopSeconds;

    /**
     * LLM 응답 하나의 tool 호출들을 함께 실행할지. null = 끔({@code QuviSettingDefaults#CONCURRENT_TOOL_EXECUTION}).
     * tool-calling node 가 모두 읽는다. 모델이 여러 호출을 <b>내게</b> 하는 {@code parallelToolCalls} 와는 다른 칸이다 —
     * 그것은 LLM 요청 파라미터이고 이것은 받은 호출의 실행 방식이다.
     */
    private Boolean concurrentToolExecution;

    /**
     * {@code MakeDataResponse} 가 같은 표로 거듭 못 채워 접게 될 때, 모델이 행에서 직접 옮긴 숫자로 답하게 둘지.
     * null = 끔({@code QuviSettingDefaults#DATA_RESPONSE_FALLBACK}) — 끄면 숫자를 말하지 않고 못 만들었다고 알린다.
     * nl2sql sqlAgent 만 읽는다.
     *
     * <p>노브를 둔 이유: 어떻게든 답이 나와야 하는 배포와 틀릴 숫자라면 답이 없는 편이 나은 배포가 갈린다.
     */
    private Boolean dataResponseFallback;

    /**
     * 이 node 에서 정의째 싣는(Resident) tool 이름. null = seed manifest 의 {@code residentIn} 을 따른다.
     * 비어 있지 않으면 manifest 를 <b>대신한다</b> — 목록에 없는 tool 은 {@code Skill}·{@code AskUserQuestion}
     * 을 빼고 이름만 실린다. 빈 목록은 "전부 Deferred" 라는 값이라 null 과 다르다. tool-calling node 가 모두 읽는다.
     *
     * <p>노브를 둔 이유: 어느 tool 을 거의 매 작업에 부르는지는 업무 domain 마다 갈려, 제품 한 벌의 manifest 로는
     * 맞출 수 없다.
     */
    private List<String> residentTools;

    /**
     * Effort Preset 마다 이 node 의 생각 수준 — 키는 Effort Preset 이름({@link NodeOverrideChoices#EFFORT_PRESETS}), 값은
     * effort. 키가 없는 Effort Preset 은 이 node 의 {@code effort} 를 따른다. null = 어느 Effort Preset 에도 정하지 않았다.
     * 그 질문에 Effort Preset 이 정해졌을 때만 읽힌다({@link EffortPresets}).
     */
    private Map<String, String> presetEfforts;

    /**
     * Decision Node 의 판정 방식 — {@link #DECISION_MODE_HEAD} 면 아래 {@link #decisionHeadId} 의 Decision Head 로,
     * {@link #DECISION_MODE_PROVIDER} 면 node 의 LLM provider 의 판정 API 로, 아니면(null 포함) 생성으로 판정한다. Decision Node 가
     * 아닌 node 는 읽지 않는다.
     */
    private String decisionMode;

    /** 판정 방식이 Decision Head 일 때 이 Version 이 쓰는 head 의 id. Decision Head 는 Universe 행이라 id 로 가리킨다. */
    private Long decisionHeadId;

    /**
     * Linking Decision Node 가 head 나 Provider Decision 으로 고를 때의 Threshold(0 초과 1 이하) — 이 값 이상인 후보를 고른다. null 이면
     * head 는 그 Training Run 이 정한 기본(질문 Coverage 가 가장 높은 것 가운데 결과 크기가 가장 작은 Threshold), Provider Decision 은 0.5 다.
     */
    private Double decisionThreshold;

    public static final String DECISION_MODE_GENERATION = "GENERATION";
    public static final String DECISION_MODE_HEAD = "HEAD";
    public static final String DECISION_MODE_PROVIDER = "PROVIDER";
    public static final List<String> DECISION_MODES = List.of(DECISION_MODE_GENERATION, DECISION_MODE_HEAD,
            DECISION_MODE_PROVIDER);

    /**
     * 이 묶음을 {@code under} 위에 항목 단위로 얹은 새 묶음 — LLM 항목과 실행 제어값 모두. 겹치는 항목은 이쪽이 이기고 비운 항목은
     * 아래 것이 그대로 올라온다.
     */
    public NodeOverride onTopOf(NodeOverride under) {
        NodeOverride merged = new NodeOverride();
        layerInto(merged, under == null ? new NodeOverride() : under);
        merged.maxIterations = pick(maxIterations, under == null ? null : under.maxIterations);
        merged.retryCount = pick(retryCount, under == null ? null : under.retryCount);
        merged.maxRepeatedFailures = pick(maxRepeatedFailures, under == null ? null : under.maxRepeatedFailures);
        merged.noProgressWarnAfter = pick(noProgressWarnAfter, under == null ? null : under.noProgressWarnAfter);
        merged.sameToolWarnAfter = pick(sameToolWarnAfter, under == null ? null : under.sameToolWarnAfter);
        merged.finalOnLimit = pick(finalOnLimit, under == null ? null : under.finalOnLimit);
        merged.finalAfterDataResponse = pick(finalAfterDataResponse, under == null ? null : under.finalAfterDataResponse);
        merged.textToolCallGuard = pick(textToolCallGuard, under == null ? null : under.textToolCallGuard);
        merged.lengthRetryNudge = pick(lengthRetryNudge, under == null ? null : under.lengthRetryNudge);
        merged.toolCallRequired = pick(toolCallRequired, under == null ? null : under.toolCallRequired);
        merged.executeSqlFromText = pick(executeSqlFromText, under == null ? null : under.executeSqlFromText);
        merged.resultViewMaxChars = pick(resultViewMaxChars, under == null ? null : under.resultViewMaxChars);
        merged.maxLoopSeconds = pick(maxLoopSeconds, under == null ? null : under.maxLoopSeconds);
        merged.concurrentToolExecution = pick(concurrentToolExecution, under == null ? null : under.concurrentToolExecution);
        merged.dataResponseFallback = pick(dataResponseFallback, under == null ? null : under.dataResponseFallback);
        merged.residentTools = pick(residentTools, under == null ? null : under.residentTools);
        merged.presetEfforts = pick(presetEfforts, under == null ? null : under.presetEfforts);
        merged.decisionMode = pick(decisionMode, under == null ? null : under.decisionMode);
        merged.decisionHeadId = pick(decisionHeadId, under == null ? null : under.decisionHeadId);
        merged.decisionThreshold = pick(decisionThreshold, under == null ? null : under.decisionThreshold);
        return merged;
    }

    private static <T> T pick(T mine, T under) {
        return mine != null ? mine : under;
    }

    public boolean hasAnyNodeOverride() {
        return hasAnyOverride() || maxIterations != null || retryCount != null
                || maxRepeatedFailures != null || noProgressWarnAfter != null
                || sameToolWarnAfter != null || finalOnLimit != null
                || finalAfterDataResponse != null || textToolCallGuard != null || lengthRetryNudge != null
                || toolCallRequired != null || executeSqlFromText != null || resultViewMaxChars != null || maxLoopSeconds != null
                || concurrentToolExecution != null
                || dataResponseFallback != null || residentTools != null || presetEfforts != null
                || decisionMode != null || decisionHeadId != null || decisionThreshold != null;
    }

    private void layerInto(NodeOverride target, NodeOverride below) {
        target.modelName = pick(modelName, below.modelName);
        target.modelType = pick(modelType, below.modelType);
        target.url = pick(url, below.url);
        target.temperature = pick(temperature, below.temperature);
        target.maxTokens = pick(maxTokens, below.maxTokens);
        target.topP = pick(topP, below.topP);
        target.topK = pick(topK, below.topK);
        target.thinkingBudget = pick(thinkingBudget, below.thinkingBudget);
        target.verbosity = pick(verbosity, below.verbosity);
        target.effort = pick(effort, below.effort);
        target.parallelToolCalls = pick(parallelToolCalls, below.parallelToolCalls);
    }

    public boolean hasAnyOverride() {
        return modelName != null || modelType != null || url != null || temperature != null || maxTokens != null
                || topP != null || topK != null || thinkingBudget != null || verbosity != null || effort != null
                || parallelToolCalls != null;
    }
}
