package com.daquv.quviagent.coordination;

import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

/** 이 요청이 가리키는 일을 메모리에 쥔 프로세스를 아는 곳 — 그 프로세스만 답할 수 있는 요청을 그쪽으로 넘기는 데 쓴다. */
@FunctionalInterface
public interface RequestOwner {

    /** @return 이 프로세스일 수도 있다. 이 요청을 모르거나 쥔 프로세스가 없으면 빈 값 */
    Optional<AgentInstance> of(HttpServletRequest request);

    /** 쥔 프로세스에 닿지 못할 때 이 프로세스가 DB 로 답해도 되는가 — 아무 일도 시작하지 않는 읽기만. */
    default boolean readableAnywhere(HttpServletRequest request) {
        return false;
    }
}
