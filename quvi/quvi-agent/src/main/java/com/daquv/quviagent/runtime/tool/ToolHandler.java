package com.daquv.quviagent.runtime.tool;

import java.time.Duration;
import java.util.Map;

import com.daquv.quviagent.runtime.loop.WorkflowControl;

/**
 * 도구 실행기. {@link #canHandle} 이 true 인 이름만 {@link #execute} 에 온다.
 *
 * <p>계약: {@code execute} 는 도구 실패를 던지지 않고 {@link ToolResponse#error} 로 돌려주는 것이 기본이다 — 던져도 호출자가
 * {@code INTERNAL_ERROR} 로 바꿔 모델에게 준다. 오래 걸리면 {@link WorkflowControl#isCancelled()} 를 본다.
 */
public interface ToolHandler {

    boolean canHandle(String toolName);

    /** 같은 응답의 이 도구 호출들을 한꺼번에 돌려도 되는가. 서브에이전트처럼 오래 걸리고 서로 기다리지 않는 도구만 true. */
    default boolean parallel() {
        return false;
    }

    /**
     * 이 도구가 사람을 기다리며 스스로 정한 기한 — 호출 하나의 제한 시간이 이보다 짧으면 이만큼은 기다린다: 사람이 답한 뒤에 한 일의 결과를 잃지
     * 않게. 기본은 없다.
     */
    default Duration waits() {
        return Duration.ZERO;
    }

    String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments)
            throws Exception;

    /**
     * 밝히지 않은 인자를 이 도구가 스스로 다루는가 — 아니면 그런 인자를 단 호출은 {@link #execute} 에 오지 않고 거절된다
     * ({@link DeclaredArguments}).
     */
    default boolean judgesUndeclaredArguments(String toolName) {
        return false;
    }

    /**
     * Group 이 먼저 묻게 한 도구를 이 실행기가 부르며 스스로 묻는가 — 붙은 서버의 도구를 게이트로 부르는 실행기만 참이다. 거짓이면 부르기 전에
     * {@link Toolbox} 가 묻는다: 잘못 거짓이면 두 번 묻고, 잘못 참이면 묻지 않고 돈다.
     */
    default boolean asksAtGate() {
        return false;
    }

    /**
     * 이 호출의 결과가 받았다는 확인뿐이라 모델이 다음 말에서 읽을 것이 없는가 — 참이면 같은 응답에 쓴 글은 결과를 기다리는 말이 아니라
     * 이미 쓴 답일 수 있다. 기본은 아니다: 아니라고 틀리면 그 글이 답에서 빠질 뿐이지만, 참이라고 틀리면 결과를 읽기 전의 말("조회해
     * 보겠습니다")이 답에 선다. quvi-data 의 같은 이름 규칙이다 — 어느 호출이 그런지는 그 도구가 정한다(이름 목록을 루프에 두면 새 도구가
     * 조용히 빠진다).
     */
    default boolean leavesNothingToRead(String toolName, Map<String, Object> arguments) {
        return false;
    }

    /**
     * 이 호출의 결과를 그리는 MCP Apps 화면의 주소 — 결과가 서버가 화면에 맡긴 것일 때만. 그 호출이 끝난 뒤 부른다. 없으면 null.
     */
    default String screenOf(String toolCallId) {
        return null;
    }

    /** 이 호출의 결과를 Tool Screen 이 그리도록 두었는가. 그 호출이 끝난 뒤 부른다. */
    default boolean keptResult(String toolCallId) {
        return false;
    }
}
