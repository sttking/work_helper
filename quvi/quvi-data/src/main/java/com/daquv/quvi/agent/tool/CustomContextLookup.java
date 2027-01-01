package com.daquv.quvi.agent.tool;

import java.util.List;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.entity.AgentCustomContext;

/**
 * custom context 항목 찾기 — {@code getContext}·{@code editContext}·{@code deleteContext} 가 공유한다.
 * kind 도 가른다: 이름만 맞는 다른 kind 를 집으면 {@code type=memory} 로 부른 삭제가 skill 을 지운다.
 * 그때는 찾지 못했다고 하지 않고 실제 kind 를 알려 거부한다.
 *
 * <p>정체성은 {@code (ownerKey, title)} 이지만 {@code owner} 는 <b>선택</b>이다: 이름이
 * 전역에서 하나뿐이면 소유자를 몰라도 찾을 수 있어야 한다. 대부분의 배포에서 이름은 겹치지
 * 않으므로, 필수로 두면 매 호출마다 목록을 먼저 부르게 만드는 값만 치른다.
 *
 * <p>겹칠 때는 <b>고르지 않고 거부한다</b> — prompt 가 같은 이름에 여러 개일 때와 같은 처리다.
 * 하나를 골라주면 agent 는 자기가 무엇을 고쳤는지 모른 채 성공 응답을 받는다.
 */
final class CustomContextLookup {

    private CustomContextLookup() {}

    /** @param error null 이면 찾은 것이고, non-null 이면 그대로 돌려줄 tool 응답이다 */
    record Result(AgentCustomContext item, String error) {
        static Result of(AgentCustomContext item) {
            return new Result(item, null);
        }

        static Result error(String error) {
            return new Result(null, error);
        }
    }

    static Result find(List<AgentCustomContext> all, String type, String name) {
        String title = name.trim();
        List<AgentCustomContext> named = all.stream().filter(r -> title.equals(r.getTitle())).toList();
        List<AgentCustomContext> byTitle = named.stream()
                .filter(r -> ListContextHandler.kindMatches(type, r))
                .toList();
        if (byTitle.isEmpty()) {
            return Result.error(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, named.isEmpty()
                    ? "Custom context not found: " + title
                    : "'" + title + "' is a " + ListContextHandler.typeOf(named.get(0)) + ", not a " + type
                            + ". Call again with type=" + ListContextHandler.typeOf(named.get(0)) + "."));
        }
        return Result.of(byTitle.get(0));
    }
}
