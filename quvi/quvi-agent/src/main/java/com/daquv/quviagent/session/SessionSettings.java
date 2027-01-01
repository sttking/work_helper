package com.daquv.quviagent.session;

import java.util.function.Supplier;

import com.daquv.quviagent.mcp.AttachedServers;

/**
 * 대화 면의 배포 설정.
 *
 * @param servers 턴이 도구를 만나는 MCP 서버들 — 대화는 모두에 붙는다. 비었으면 턴에 MCP 도구가 없고 답 속의 데이터 표도 없다
 * @param model   {@code capabilities} 가 알리는 모델 이름 — 배포의 기본 모델이라 등록이 바뀌면 따라간다. 모르면 null 을 준다
 */
record SessionSettings(AttachedServers servers, Supplier<String> model) {
}
