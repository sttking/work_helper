package com.daquv.quvi.dto.tool;

import com.daquv.quvi.agent.tool.settings.IssuedSecret;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 콘솔 확인 카드의 [적용] 응답 — 누른 사람의 브라우저에만 간다.
 *
 * @param result 편집 도구의 응답 data
 * @param issued 저장이 발급한 비밀. 카드가 한 번 보이고 대화에 옮기지 않는다
 */
public record ConfirmCardApplied(Object result,
                                 @JsonInclude(JsonInclude.Include.NON_EMPTY) List<IssuedSecret> issued) {
}
