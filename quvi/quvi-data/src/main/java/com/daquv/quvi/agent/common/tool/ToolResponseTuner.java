package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolResponse;
/**
 * tool 응답이 agent 에 가기 직전의 후처리 — {@link ToolDispatcher} 가 모든 호출 결과에 건다.
 *
 * <p>계약: 돌려주는 문자열은 입력과 같은 종류의 응답이어야 한다({@link ToolResponse#isError} 판정이 바뀌지 않는다).
 * 적용할 것이 없으면 입력을 그대로 돌려준다.
 */
@FunctionalInterface
public interface ToolResponseTuner {

    ToolResponseTuner NONE = (versionId, tool, response) -> response;

    /** @param versionId 이 호출이 읽는 version. 모르면 null — 그때는 고치지 않는다 */
    String tune(Long versionId, String tool, String response);
}
