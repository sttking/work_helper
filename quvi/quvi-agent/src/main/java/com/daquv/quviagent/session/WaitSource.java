package com.daquv.quviagent.session;

import com.fasterxml.jackson.databind.JsonNode;

/** 대화가 기다리는 것을 그 사람으로 읽는 길 — 등록된 MCP Server 의 읽는 도구 하나를 부른다. */
public interface WaitSource {

    /** 읽지 못했다 — 글은 사람에게 전할 까닭이다. */
    final class Unread extends RuntimeException {

        public Unread(String message) {
            super(message, null, false, false);
        }
    }

    /**
     * 사람 없이 되풀이해 불러도 되는 도구인가 — 서버가 읽기만 한다고 밝힌 것만이다.
     *
     * @throws Unread 그런 도구가 없거나, 읽기만 한다고 밝히지 않았거나, 서버에 묻지 못했을 때
     */
    void check(String person, String server, String tool);

    /**
     * @param arguments JSON 객체의 글
     * @throws Unread 읽지 못했을 때
     */
    JsonNode read(String person, Long universeId, String server, String tool, String arguments);
}
