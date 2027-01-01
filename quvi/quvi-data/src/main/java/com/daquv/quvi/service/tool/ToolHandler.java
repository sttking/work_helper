package com.daquv.quvi.service.tool;

import java.util.Map;
import java.util.Optional;


/**
 * Tool handler 공통 인터페이스 — {@code S} 로 자기 domain state 에만 결합된다.
 *
 * <p>{@code toolName} 의 형태는 구현체에 따라 다르다 — native 핸들러는 맨 이름({@code "ExecuteSql"}),
 * {@code McpToolHandler} 만 alias 로 namespace 된 이름({@code alias + "__" + 원격이름},
 * {@code McpToolRegistry.NAMESPACE_SEPARATOR})을 받는다.
 *
 * <p>{@code canHandle} 이 true 인 이름만 {@code execute} 에 온다 — 구현체가 다시 검사할 필요는
 * 없지만, 두 판정이 갈리면 dispatch 가 조용히 빈다.
 */
public interface ToolHandler<S extends ToolCallState> {

    String execute(S state, String toolName, Map<String, Object> arguments)
            throws Exception;

    boolean canHandle(String toolName);

    /**
     * 같은 LLM 응답의 다른 호출과 함께, 다른 스레드에서 실행돼도 되는가. 기본은 아니다 — 아니면 그 호출은 앞뒤 호출이
     * 끝난 뒤 혼자 돈다.
     *
     * <p>계약: true 인 이름의 실행은 state 를 고치지 않거나 잠그며 고치고, 그 결과가 같은 응답의 다른 호출과의 선후에
     * 기대지 않는다. turn 을 끝내지 않고, 같은 응답의 다른 호출이 남긴 것을 읽지 않는다. 호출 id 는 그 호출을 돌리는
     * 스레드에 묶여 오므로 progress 를 다른 스레드에서 내려면 첫머리에 읽어 들고 간다. 결과를 대화에 붙이는 일은 node 가
     * 부른 순서대로 한다.
     */
    default boolean concurrentSafe(String toolName) {
        return false;
    }

    /**
     * 이 호출을 Audit Log 에 남긴 자리가 이 핸들러가 부른 다른 표면인가 — 그 표면에 닿지 못했다고 말하는 응답이면 아니다.
     * 참이면 {@code ToolDispatcher} 는 이 결과를 남기지 않는다 — 두 자리가 다 남기면 한 조작이 두 줄이 된다. 기본은 아니다.
     */
    default boolean recordedElsewhere(String toolName, String response) {
        return false;
    }

    /**
     * 이 호출의 결과가 받았다는 확인뿐이라 모델이 다음 말에서 읽을 것이 없는가 — 참이면 같은 응답에 쓴 글은 결과를 기다리는 말이
     * 아니라 이미 쓴 답일 수 있다. 기본은 아니다: 아니라고 틀리면 그 글이 답에서 빠질 뿐이지만, 참이라고 틀리면 결과를 읽기 전의
     * 말("조회해 보겠습니다")이 답에 선다. {@code arguments} 는 인자를 읽지 못했으면 null 일 수 있다.
     */
    default boolean leavesNothingToRead(String toolName, Map<String, Object> arguments) {
        return false;
    }

    /**
     * 이 호출의 Audit Log 대상 — 인자가 풀리는 항목의 이름. 인자 글자가 그 이름이 아닐 수 있는 핸들러(physical 이름도 받는
     * Semantic Layer 편집)가 덮는다. 빈 값이면 {@code ToolDispatcher} 가 인자 글자로 정한다({@code ToolAuditTarget}).
     *
     * <p>계약: {@code execute} <b>전에</b> 불린다 — 지우는 호출은 지나간 뒤에 이름을 읽을 행이 없다. 던져도 빈 값으로 읽힌다.
     */
    default Optional<String> auditTarget(S state, String toolName, Map<String, Object> arguments) {
        return Optional.empty();
    }

    /**
     * 인자를 읽지 못해 실행되지 않은 호출을 알린다 — 그 호출도 기록해야 하는 핸들러가 덮는다. 인자가 JSON 으로 읽히지 않으면
     * node 가 {@code execute} 앞에서 막으므로, 이것이 그 호출이 핸들러에 닿는 유일한 길이다. {@code arguments} 는
     * {@code ToolCall.unparsedArguments} 의 표지다.
     */
    default void unreadable(S state, String toolName, Map<String, Object> arguments, String errorResponse) {
    }
}
